package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.agent.registry.service.AgentConnectorService;
import cc.guyimaple.project.agent.registry.service.AgentRegistry;
import cc.guyimaple.project.babata.model.service.ModelConnectorService;
import cc.guyimaple.project.babata.capability.service.CapabilitySearch;
import cc.guyimaple.project.babata.domain.task.*;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import cc.guyimaple.project.babata.task.domain.entity.TaskProposalEntity;
import cc.guyimaple.project.babata.task.domain.repository.TaskProposalRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRunRepository;
import cc.guyimaple.project.babata.task.service.ManualTaskService;
import cc.guyimaple.project.babata.task.service.TaskProposalService;
import cc.guyimaple.project.babata.tasksdk.*;
import cc.guyimaple.project.babata.tasksdk.service.TaskClient;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import java.util.stream.Collectors;

/** 按提案范围分发文本流程、指定设备与求职委派，提交共享同一事务和来源锁。 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DelegationServiceImpl implements TaskClient {
    private final cc.guyimaple.project.babata.task.service.PlanService plans;
    private final cc.guyimaple.project.babata.task.service.TaskRunService cancellations;
    private final cc.guyimaple.project.babata.task.domain.repository.TaskRevisionRepository revisions;
    private final cc.guyimaple.project.babata.task.service.RecruitmentService recruitment;
    private final OwnerContext owners;
    private final TaskProposalRepository rows;
    private final TaskProposalService proposals;
    private final ManualTaskService tasks;
    private final TaskRepository records;
    private final TaskRunRepository runs;
    private final CapabilitySearch search;
    private final AgentConnectorService connectors;
    private final AgentRegistry registry;
    private final ModelConnectorService models;

    /** 列出内置文本助手和显式绑定的在线 ACP，保留设备身份供核对。 */
    public List<Choice> choices() {
        return search.search("agent-connector:", 50).stream()
                .filter(c -> Set.of("AGENT", "LOCAL_ACP").contains(c.kind()) && c.status().equals("AVAILABLE"))
                .sorted(Comparator.comparing(c -> c.deviceId() != null))
                .limit(20).map(c -> new Choice(c.ref(), c.name(), c.description(), c.deviceId(),
                        c.deviceName(), c.toolId(), c.deviceVersion())).toList();
    }

    private Choice requireChoice(String ref) {
        return choices().stream().filter(c -> c.ref().equals(ref)).findFirst().orElseThrow(TaskConflict::new);
    }

    /** 预检文本输入和固定图；同一消息被赋予不同目标或执行器时拒绝覆盖。 */
    @Transactional
    public TaskCard preview(Delegation command) {
        if (command.input() == null || command.input().isBlank() || command.input().length() > 32000)
            throw new IllegalArgumentException();
        if (command.steps() != null || command.trigger() != null || command.tokenBudget() != null
                || command.misfire() != null || command.reentry() != null)
            return workflow(command);
        if (command.executorRef() != null && command.executorRef().matches("workflow:[1-9][0-9]{0,17}"))
            return published(command);
        var choice = requireChoice(command.executorRef());
        if (choice.deviceId() != null) {
            // 设备声明只证明能通信，写入与测试必须另有设备本地的一次性许可。
            var constraints = Map.of("scope", "ACP", "executorName", choice.deviceName() + " #" + choice.deviceId()
                    + " / " + choice.toolId() + " · " + choice.name(), "device", choice.deviceId(), "generation", choice.deviceVersion());
            return draft(command.conversationId(), command.messageId(), new ProposalContent(command.objective(),
                    List.of("返回分析或可核对的差异与测试回执"), constraints,
                    new ProposalTrigger("IMMEDIATE", null, null, null), choice.ref(), command.input(), List.of()));
        }
        var content = new ProposalContent(command.objective(), List.of("交付文本结果"),
                Map.of("executorName", choice.name(), "scope", "TEXT_ONLY"),
                new ProposalTrigger("IMMEDIATE", null, null, null), choice.ref(), command.input(), List.of());
        return draft(command.conversationId(), command.messageId(), content);
    }

    private TaskCard workflow(Delegation command) {
        var refs = command.steps() == null ? List.of(command.executorRef()) : command.steps();
        if (refs.isEmpty() || refs.size() > 20 || !refs.getFirst().equals(command.executorRef())
                || command.objective() == null || command.objective().length() > 100) throw new IllegalArgumentException();
        var available = choices().stream().filter(c -> c.deviceId() == null).collect(Collectors.toMap(Choice::ref, Choice::name));
        if (!available.keySet().containsAll(refs)) throw new TaskConflict();
        var timing = command.trigger();
        var trigger = timing == null ? new ProposalTrigger("IMMEDIATE", null, null, null)
                : new ProposalTrigger(timing.type(), timing.cron(), timing.timezone(), timing.event());
        var misfire = Objects.requireNonNullElse(command.misfire(), "SKIP");
        var reentry = Objects.requireNonNullElse(command.reentry(), "SKIP");
        if (!Set.of("SKIP","ONCE").contains(misfire) || !Set.of("SKIP","ALLOW").contains(reentry)
                || trigger.cron() != null && trigger.cron().strip().split("\\s+").length != 6)
            throw new IllegalArgumentException();
        var constraints = Map.of("scope", "WORKFLOW", "steps", String.join(",", refs),
                "executorName", refs.stream().map(available::get).collect(Collectors.joining(" → ")),
                "budget", Objects.toString(command.tokenBudget(), "131072"), "misfire", misfire, "reentry", reentry);
        var content = new ProposalContent(command.objective(), List.of("交付末步文本"), constraints,
                trigger, command.executorRef(), command.input(), List.of());
        plans.validateText(body(content));
        return draft(command.conversationId(), command.messageId(), content);
    }

    private Map<String,Object> body(ProposalContent content) {
        // 只从白名单引用生成串行 DSL，路径和依赖由服务端生成。
        var nodes = new ArrayList<Map<String,Object>>();
        var edges = new ArrayList<Map<String,String>>();
        for (var ref : content.constraints().get("steps").split(",")) {
            int i = nodes.size();
            var input = i == 0 ? "${input.text}" : "${steps.s" + i + ".output.text}";
            nodes.add(Map.of("id", "s" + (i+1), "type", "AGENT", "ref", ref, "input", Map.of("text", input)));
            if (i > 0) edges.add(Map.of("from", "s" + i, "to", "s" + (i+1)));
        }
        return Map.of("schemaVersion", 1, "entry", "s1", "nodes", nodes, "edges", edges,
                "policy", Map.of("tokenBudget", Integer.parseInt(content.constraints().get("budget"))));
    }

    private TaskCard published(Delegation command) {
        long id = Long.parseLong(command.executorRef().substring("workflow:".length()));
        var definition = plans.get("workflows", id, null);
        int revision = (int) definition.get("published");
        if (revision < 1) throw new TaskConflict();
        var version = plans.get("workflows", id, revision);
        var body = cc.guyimaple.project.babata.orchestration.PlanCompiler.object(version.get("body"));
        var nodes = cc.guyimaple.project.babata.orchestration.PlanCompiler.compile(body, false, null);
        var refs = nodes.stream().map(n -> (String) n.get("ref")).filter(Objects::nonNull).distinct().toList();
        // 仅支持已校验的会议模板、纯渲染图与受限动态计划。
        boolean meeting = refs.contains("asr.transcribe@1") && refs.contains("mock.write@1");
        if (!meeting && !body.containsKey("planner") && !refs.stream().allMatch(
                cc.guyimaple.project.babata.orchestration.PlanCompiler.FILES::containsKey)) throw new TaskConflict();
        if (meeting && (nodes.size() != 5 || !nodes.stream().map(n -> n.get("type")).toList()
                .equals(List.of("WAIT_EVENT","TOOL","AGENT","APPROVAL","TOOL"))
                || !nodes.get(2).get("ref").toString().startsWith("agent:"))) throw new TaskConflict();
        if (meeting && command.input().strip().split("\\s+").length != 2) throw new IllegalArgumentException();
        var label = (meeting ? "模拟转写与发布 · " : "") + definition.get("name") + " v" + revision + " · " + String.join(", ", refs)
                + " · " + body.get("policy");
        var constraints = Map.of("scope", "PUBLISHED", "executorName", label, "definition", Long.toString(id),
                "revision", Integer.toString(revision), "format", meeting ? "meeting" : "text");
        return draft(command.conversationId(), command.messageId(), new ProposalContent(command.objective(),
                List.of("按指定版本运行一次"), constraints, new ProposalTrigger("IMMEDIATE", null, null, null),
                command.executorRef(), command.input(), List.of()));
    }

    private TaskCard draft(long conversation, long message, ProposalContent content) {
        var proposal = proposals.draft(conversation, message, content);
        if (!content.equals(proposal.content())) throw new TaskConflict();
        return card(Long.parseLong(proposal.id()));
    }

    /** 首次确认在同一事务提交创建或变更并登记回执。拒绝后不可再次提交。 */
    @Transactional
    public TaskCard decide(long id, Decision decision) {
        var owner = owners.currentId();
        var row = rows.findLockedByOwnerIdAndId(owner, id).orElseThrow();
        if (decision.approved() == null || row.getRevision() != decision.revision()
                || !row.getDigest().equals(decision.digest())) throw new TaskConflict();
        // 回执重放不能重新解析已变更的候选，也不能再次启动。
        if (row.isRejected() || row.getTaskId() != null) {
            if (decision.approved() == row.isRejected()) throw new TaskConflict();
            return view(row);
        }
        if (!decision.approved()) {
            row.setRejected(true);
            return view(row);
        }
        var content = proposals.get(id).content();
        if ("PUBLISHED".equals(content.constraints().get("scope"))) {
            // 持有定义锁直至提交，确认旧卡不能触发新版本。
            var data = content.constraints();
            long definition = Long.parseLong(data.get("definition"));
            var current = plans.get("workflows", definition, null);
            if (!current.get("published").toString().equals(data.get("revision"))) throw new TaskConflict();
            Map<String,Object> input = Map.of("text", content.input());
            if ("meeting".equals(data.get("format"))) {
                var parts = content.input().strip().split("\\s+");
                input = Map.of("audioId", parts[0], "key", parts[1]);
            }
            row.setRunId(plans.invoke("workflows", definition, "proposal-" + id, input));
            proposals.recordSubmission(id, decision.revision(), decision.digest(), Long.parseLong((String) current.get("taskId")));
            return view(row);
        }
        if ("CONTROL".equals(content.constraints().get("scope"))) {
            long target = apply(content);
            proposals.recordSubmission(id, decision.revision(), decision.digest(), target);
            return view(row);
        }
        if ("WORKFLOW".equals(content.constraints().get("scope"))) {
            // 复用定义创建的唯一任务，发布或绑定失败时回滚整个决定。
            var available = choices().stream().filter(c -> c.deviceId() == null).map(Choice::ref).collect(Collectors.toSet());
            if (!available.containsAll(List.of(content.constraints().get("steps").split(",")))) throw new TaskConflict();
            var graph = body(content);
            plans.validateText(graph);
            // 任务允许同名，画布定义名在账户内必须唯一。
            var title = content.objective();
            var def = plans.create("workflows", title.substring(0, title.offsetByCodePoints(0,
                    Math.min(38, title.codePointCount(0, title.length())))) + " #" + id, graph);
            var version = plans.publish("workflows", Long.parseLong((String) def.get("id")), (long) def.get("version"));
            long task = Long.parseLong((String) def.get("taskId"));
            row.setRunId(tasks.bind(task, (String) version.get("id"), content));
            proposals.recordSubmission(id, decision.revision(), decision.digest(), task);
            return view(row);
        }
        if ("RECRUIT".equals(content.constraints().get("scope"))) {
            long task = recruitment.create(content);
            proposals.recordSubmission(id, decision.revision(), decision.digest(), task);
            return view(row);
        }
        if ("ACP".equals(content.constraints().get("scope"))) {
            var target = requireChoice(content.executorRef());
            if (!content.constraints().get("device").equals(target.deviceId())
                    || !content.constraints().get("generation").equals(target.deviceVersion())) throw new TaskConflict();
            long connector = Long.parseLong(target.ref().split("[:@]")[1]);
            var selected = connectors.select(connector);
            if (!target.deviceId().equals(Objects.toString(selected.deviceConnectorId()))) throw new TaskConflict();
            var taskId = tasks.create(connector, content.objective(), null, null, true);
            var policy = records.findByOwnerIdAndId(owner, taskId).orElseThrow().getPolicySnapshot();
            policy.put("acpDevice", target.deviceId());
            policy.put("acpTrigger", "MANUAL:proposal-" + id);
            policy.put("acpVersion", target.deviceVersion());
            row.setRunId(tasks.start(taskId, "proposal-" + id, content.input()));
            proposals.recordSubmission(id, decision.revision(), decision.digest(), taskId);
            return view(row);
        }
        if (content.trigger() == null || !content.missing().isEmpty() || !"TEXT_ONLY".equals(content.constraints().get("scope"))
                || !"IMMEDIATE".equals(content.trigger().type())) throw new TaskConflict();
        var ref = requireChoice(content.executorRef()).ref();
        long connector = Long.parseLong(ref.substring("agent-connector:".length(), ref.indexOf('@')));
        // 使用发布时固定的模型修订复核地址白名单及凭据能否解析，全程不发起推理。
        var selected = connectors.select(connector);
        if (selected.agentVersionId() == null) throw new TaskConflict();
        models.forTask(registry.version(selected.agentId(), selected.agentVersionId()).modelRevisionId());
        var taskId = tasks.create(connector, content.objective(), null, null, true);
        // 在首次快照前收窄工具范围，后续从任务中心手动启动也不能扩大权限。
        var task = records.findByOwnerIdAndId(owner, taskId).orElseThrow();
        task.getPolicySnapshot().put("textOnly", true);
        long runId = tasks.start(taskId, "proposal-" + id, content.input());
        proposals.recordSubmission(id, decision.revision(), decision.digest(), taskId);
        row.setRunId(runId);
        return view(row);
    }

    /** 查询原始回执，不依赖当前连接器是否仍在线。 */
    public TaskCard card(long id) {
        return view(rows.findByOwnerIdAndId(owners.currentId(), id).orElseThrow());
    }

    private TaskCard view(TaskProposalEntity row) {
        var content = proposals.get(row.getId()).content();
        String conflict = null;
        if (row.getTaskId() == null && !row.isRejected() && "CONTROL".equals(content.constraints().get("scope"))) {
            // 失败后刷新原卡片，展示当前版本，禁止用旧确认覆盖其他会话的修改。
            var data = content.constraints();
            var task = records.findByOwnerIdAndId(row.getOwnerId(), Long.valueOf(data.get("task"))).orElseThrow();
            if (task.getVersion() != Long.parseLong(data.get("version")))
                conflict = "任务已变更至 v" + task.getVersion() + " · " + task.getState() + " · "
                        + timing(task.getPolicySnapshot()) + "。请重新提出变更。";
        }
        return new TaskCard(row.getId().toString(), row.getRevision(), row.getDigest(), content.objective(),
                content.input(), content.executorRef(), content.constraints().get("executorName"),
                row.isRejected() ? "REJECTED" : row.getTaskId() == null ? "PENDING" : "SUBMITTED",
                Objects.toString(row.getTaskId(), null), Objects.toString(row.getRunId(), null), schedule(content), conflict, content.constraints().get("scope"));
    }

    private String schedule(ProposalContent content) {
        if ("PUBLISHED".equals(content.constraints().get("scope"))) return "单次运行 · 使用已发布版本";
        if ("RECRUIT".equals(content.constraints().get("scope"))) return "求职任务";
        if ("ACP".equals(content.constraints().get("scope"))) return "指定设备 ACP · 使用本机权限，工程写入需本机许可";
        if ("CONTROL".equals(content.constraints().get("scope"))) return "变更任务";
        if (!"WORKFLOW".equals(content.constraints().get("scope"))) return null;
        var t = content.trigger();
        var label = switch (t.type()) {
            case "CRON" -> t.cron() + " " + t.timezone()
                    + (t.event() == null ? "" : " · 事件 " + t.event()) + " · 漏触发 " + content.constraints().get("misfire");
            case "EVENT" -> "事件 " + t.event();
            case "MANUAL" -> "手动启动";
            default -> "立即启动";
        };
        return label + " · 重入 " + content.constraints().get("reentry") + " · 每轮 "
                + content.constraints().get("budget") + " Token";
    }

    /** 先消除同名歧义，查询只返回摘要，控制操作固定当前版本等待用户确认。 */
    @Transactional
    public ManagementReply manage(Management command) {
        var owner = owners.currentId();
        var name = command.task();
        if (name == null || name.isBlank()) return new ManagementReply("请提供任务名称或编号。", null);
        var matches = name.matches("[1-9][0-9]{0,18}")
                ? records.findByOwnerIdAndId(owner, Long.valueOf(name)).stream().toList()
                : records.findTop2ByOwnerIdAndObjective(owner, name);
        if (matches.isEmpty()) return new ManagementReply("未找到任务，请核对编号。", null);
        if (matches.size() > 1) return new ManagementReply("存在同名任务，请提供编号 " +
                matches.stream().map(t -> t.getId().toString()).collect(Collectors.joining("、")), null);
        var task = matches.getFirst();
        var id = task.getId();
        var summary = "任务 " + id + " · " + task.getObjective() + " · " + task.getState() + " · v" + task.getVersion();
        if ("HISTORY".equals(command.operation())) {
            var current = tasks.detail(id);
            var changes = revisions.findTop10ByOwnerIdAndTaskIdOrderByRevisionDesc(owner, id).reversed().stream()
                    .map(r -> "修订 " + r.getRevision() + " " + r.getSnapshot().get("state") + " "
                            + timing((Map<?,?>) r.getSnapshot().get("policy"))).collect(Collectors.joining(" → "));
            var history = tasks.history(id, 10, 0).stream().map(r -> "运行 " + r.get("runId") + " · " + r.get("state")
                    + " · 流程 " + r.get("planVersion") + " · 修订 " + r.get("triggerVersion")).collect(Collectors.joining("\n"));
            return new ManagementReply(summary + " · 下次执行 " + current.getOrDefault("nextFireAt","无")
                    + "\n" + changes + "\n" + history, null);
        }
        var binding = "";
        if ("REBIND".equals(command.operation())) {
            var published = plans.latest(id);
            binding = published.get("id").toString();
            // 将即将生效的节点、映射和预算一起纳入用户核对的摘要。
            summary += "\n" + tools.jackson.databind.json.JsonMapper.builder().build()
                    .writeValueAsString(published.get("body"));
        }
        if ("CANCEL_RUN".equals(command.operation()) && (command.runId() == null
                || !command.runId().matches("[1-9][0-9]{0,18}")
                || runs.findByOwnerIdAndId(owner, Long.valueOf(command.runId()))
                .filter(run -> run.getTaskId().equals(id)).isEmpty()))
            return new ManagementReply("请提供该任务的运行编号。", null);
        var change = switch (command.operation()) {
            case "REBIND" -> "流程版本 " + task.getPolicySnapshot().get("boundVersion") + " → " + binding;
            case "RESCHEDULE" -> {
                if (!task.getPolicySnapshot().containsKey("cron") || command.cron() == null
                        || command.cron().strip().split("\\s+").length != 6) throw new IllegalArgumentException();
                yield task.getPolicySnapshot().get("cron") + " " + task.getPolicySnapshot().get("timezone")
                        + " → " + command.cron() + " " + command.timezone();
            }
            case "PAUSE" -> "暂停后续触发";
            case "RESUME" -> "恢复后续触发";
            case "STOP" -> "永久终止后续触发";
            case "CANCEL_RUN" -> "仅取消运行 " + command.runId();
            default -> throw new IllegalArgumentException();
        };
        var trigger = "RESCHEDULE".equals(command.operation())
                ? new ProposalTrigger("CRON", command.cron(), command.timezone(), null)
                : new ProposalTrigger("MANUAL", null, null, null);
        var constraints = Map.of("scope", "CONTROL", "operation", command.operation(), "task", id.toString(),
                "binding", binding, "version", Long.toString(task.getVersion()), "executorName", change, "run", Objects.toString(command.runId(),""));
        var card = draft(command.conversationId(), command.messageId(), new ProposalContent(change, List.of(change),
                constraints, trigger, task.getExecutorRef(), summary, List.of()));
        return new ManagementReply("请核对任务与变更后确认。", card.id());
    }

    private String timing(Map<?,?> policy) {
        var label = policy.containsKey("cron") ? policy.get("cron") + " " + policy.get("timezone")
                : Objects.toString(policy.get("event"), "手动");
        return label + " · 流程 " + Objects.toString(policy.get("boundVersion"), "无")
                + " · 授权 " + Objects.toString(policy.get("grantRevision"), "无");
    }

    private long apply(ProposalContent content) {
        var data = content.constraints();
        long id = Long.parseLong(data.get("task"));
        long version = Long.parseLong(data.get("version"));
        switch (data.get("operation")) {
            case "PAUSE" -> tasks.change(id, version, TaskState.PAUSED);
            case "RESUME" -> tasks.change(id, version, TaskState.ACTIVE);
            case "STOP" -> tasks.change(id, version, TaskState.CANCELLED);
            case "REBIND" -> tasks.rebind(id, version, data.get("binding"));
            case "RESCHEDULE" -> tasks.reschedule(id, version, content.trigger().cron(), content.trigger().timezone());
            case "CANCEL_RUN" -> {
                var owner = owners.currentId();
                var task = records.findLockedByOwnerIdAndId(owner, id).orElseThrow();
                long run = Long.parseLong(data.get("run"));
                if (task.getVersion() != version || !runs.findByOwnerIdAndId(owner, run).orElseThrow().getTaskId().equals(id))
                    throw new TaskConflict();
                cancellations.cancel(owner, run);
            }
            default -> throw new TaskConflict();
        }
        return id;
    }

    /** 批量读取本人最近的委派与首轮状态，查询不触发新任务。 */
    public String recent() {
        var owner = owners.currentId();
        var recent = rows.findTop10ByOwnerIdAndTaskIdIsNotNullOrderBySubmittedAtDesc(owner);
        if (recent.isEmpty()) return "还没有通过 Babata 提交的任务。";
        var ids = recent.stream().map(TaskProposalEntity::getRunId).filter(Objects::nonNull).toList();
        var states = (ids.isEmpty() ? List.<cc.guyimaple.project.babata.task.domain.entity.TaskRunEntity>of() : runs.findAllById(ids)).stream()
                .filter(run -> owner.equals(run.getOwnerId())).collect(Collectors.toMap(r -> r.getId(), r -> r.getState().name()));
        return recent.stream().map(row -> "任务 " + row.getTaskId() + " · " + row.getContent().get("objective")
                + " · " + (row.getRunId() == null ? "已提交" : states.getOrDefault(row.getRunId(), "未知"))).collect(Collectors.joining("\n\n"));
    }
    /** 将岗位偏好与模拟权限完全展开，真实来源只能由用户主动导入。 */
    @Transactional
    public TaskCard recruit(JobSearch r) {
        boolean mock = "MOCK".equals(r.mode());
        if (!mock && !"IMPORT".equals(r.mode()) || !Set.of("Java-v1","Go-v1").contains(r.resume())
                || r.salaryK() < 0 || r.salaryK() > 999 || r.exclude() == null || r.exclude().length() > 80
                || mock && (r.dailyLimit() < 1 || r.dailyLimit() > 100 || r.cron() == null
                || r.cron().strip().split("\\s+").length != 6)) throw new IllegalArgumentException();
        var label = mock ? "P3 合成站 / demo" : "仅人工导入，不自动扫描或发送";
        var trigger = mock ? new ProposalTrigger("CRON", r.cron(), "Asia/Shanghai", null)
                : new ProposalTrigger("MANUAL", null, null, null);
        var policy = Map.of("scope","RECRUIT", "mode",r.mode(), "executorName",label, "resume",r.resume(),
                "salaryK",Integer.toString(r.salaryK()), "exclude",r.exclude(), "limit",mock ? Integer.toString(r.dailyLimit()) : "0");
        var summary = label + " · " + r.resume() + " · 重庆后端 · 最低月薪 " + r.salaryK() + "K · 排除 " + r.exclude()
                + (mock ? " · " + r.cron() + " Asia/Shanghai · 每日首次模拟沟通上限 " + r.dailyLimit()
                + " · 自动回复仅限开发方向，其他问题需审批" : " · 只生成草稿，用户自行处理");
        return draft(r.conversationId(), r.messageId(), new ProposalContent("重庆后端求职", List.of("匹配证据与沟通记录"),
                policy,trigger,"recruitment",summary,List.of()));
    }

}
