package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.task.domain.enums.ExecutionState;
import cc.guyimaple.project.babata.task.domain.ProposalContent;
import cc.guyimaple.project.babata.task.domain.ProposalTrigger;
import cc.guyimaple.project.babata.task.domain.enums.TaskState;
import cc.guyimaple.project.babata.delegation.web.response.Choice;
import cc.guyimaple.project.babata.delegation.domain.dto.ConfigurationTurn;
import cc.guyimaple.project.babata.delegation.web.request.Decision;
import cc.guyimaple.project.babata.delegation.domain.dto.Delegation;
import cc.guyimaple.project.babata.delegation.web.request.DiscoveryRequest;
import cc.guyimaple.project.babata.delegation.domain.dto.Management;
import cc.guyimaple.project.babata.delegation.domain.dto.ManagementReply;
import cc.guyimaple.project.babata.delegation.web.response.TaskCard;
import cc.guyimaple.project.babata.task.domain.entity.TaskProposalEntity;
import cc.guyimaple.project.babata.common.exception.TaskConflict;
import cc.guyimaple.project.babata.task.domain.repository.TaskProposalRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRunRepository;
import cc.guyimaple.project.babata.agent.service.AgentConnectorService;
import cc.guyimaple.project.babata.capability.service.CapabilitySearch;
import cc.guyimaple.project.babata.model.service.ModelConnectorService;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import cc.guyimaple.project.babata.task.service.ManualTaskService;
import cc.guyimaple.project.babata.task.service.TaskProposalService;
import cc.guyimaple.project.babata.delegation.service.DelegationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import java.util.stream.Collectors;

/** 按提案范围绑定版本化能力和触发策略，提交共享同一事务和来源锁。 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DelegationServiceImpl implements DelegationService {
    private final cc.guyimaple.project.babata.task.service.PlanService plans;
    private final cc.guyimaple.project.babata.task.service.TaskRunService cancellations;
    private final cc.guyimaple.project.babata.task.domain.repository.TaskRevisionRepository revisions;
    private final cc.guyimaple.project.babata.task.service.CapabilityGateway gateway;
    private static final tools.jackson.databind.json.JsonMapper JSON = tools.jackson.databind.json.JsonMapper.builder().build();
    private final OwnerContext owners;
    private final TaskProposalRepository rows;
    private final TaskProposalService proposals;
    private final ManualTaskService tasks;
    private final TaskRepository records;
    private final TaskRunRepository runs;
    private final cc.guyimaple.project.babata.task.domain.repository.TaskWaitRepository waits;
    private final cc.guyimaple.project.babata.orchestration.domain.repository.PlanVersionRepository versions;
    private final cc.guyimaple.project.babata.task.service.TaskProgress progress;
    private final RevisionLog log;
    private final cc.guyimaple.project.babata.task.service.ConfigurationService configurations;
    private final CapabilitySearch search;
    private final AgentConnectorService connectors;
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
        if (command.executorRef() == null) throw new IllegalArgumentException();
        if ("plan:generated".equals(command.executorRef())) {
            if (command.requirements()!=null || command.trigger()!=null || command.steps()!=null) throw new IllegalArgumentException();
            var value = request(command.input());
            var binding = plans.preview(value.get("plan"),value.get("input"));
            var label = value.get("plan").containsKey("planner") ? "动态计划" : "固定工作流";
            return draft(command.conversationId(),command.messageId(),new ProposalContent(command.objective(),
                    List.of("核对步骤输出及交付回执"),Map.of("scope","GENERATED","executorName",label,"binding",binding),
                    new ProposalTrigger("IMMEDIATE",null,null,null),command.executorRef(),command.input(),List.of()));
        }
        if (!command.executorRef().startsWith("agent-connector:")) return capability(command);
        if (command.requirements() != null || command.steps() != null || command.trigger() != null
                || command.misfire() != null || command.reentry() != null)
            return workflow(command);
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

    private Map<String,Map<String,Object>> request(String payload) {
        Map<String,Map<String,Object>> value = JSON.readValue(payload,new tools.jackson.core.type.TypeReference<>() {});
        if (!value.keySet().equals(Set.of("plan","input"))) throw new IllegalArgumentException();
        return value;
    }

    private TaskCard workflow(Delegation command) {
        var refs = command.steps() == null ? List.of(command.executorRef()) : command.steps();
        if (refs.isEmpty() || refs.size() > 20 || !refs.getFirst().equals(command.executorRef())
                || command.objective() == null || command.objective().length() > 100) throw new IllegalArgumentException();
        var available = choices().stream().filter(c -> c.deviceId() == null).collect(Collectors.toMap(Choice::ref, Choice::name));
        if (!available.keySet().containsAll(refs)) throw new TaskConflict();
        var timing = command.trigger();
        var trigger = timing == null ? new ProposalTrigger("IMMEDIATE", null, null, null)
                : new ProposalTrigger(timing.type(), timing.cron(), timing.timezone(), timing.event(), timing.executeAt());
        var misfire = Objects.requireNonNullElse(command.misfire(), "SKIP");
        var reentry = Objects.requireNonNullElse(command.reentry(), "SKIP");
        if (!Set.of("SKIP","ONCE").contains(misfire) || !Set.of("SKIP","ALLOW").contains(reentry)
                || trigger.cron() != null && trigger.cron().strip().split("\\s+").length != 6)
            throw new IllegalArgumentException();
        var constraints = Map.of("scope", "WORKFLOW", "steps", String.join(",", refs),
                "executorName", refs.stream().map(available::get).collect(Collectors.joining(" → ")),
                "misfire", misfire, "reentry", reentry);
        var content = new ProposalContent(command.objective(), List.of("交付末步文本"), requirements(command, constraints),
                trigger, command.executorRef(), command.input(), List.of());
        plans.validateText(body(content));
        return draft(command.conversationId(), command.messageId(), content);
    }

    private Map<String,Object> body(ProposalContent content) {
        return TextWorkflow.build(List.of(content.constraints().get("steps").split(",")));
    }

    private TaskCard capability(Delegation command) {
        if (command.steps()!=null) throw new IllegalArgumentException();
        var ref = command.executorRef();
        var target = search.resolve(ref);
        boolean plan = Set.of("WORKFLOW","TEAM").contains(target.kind());
        var timing = command.trigger();
        var trigger = timing == null ? new ProposalTrigger("IMMEDIATE",null,null,null)
                : new ProposalTrigger(timing.type(),timing.cron(),timing.timezone(),timing.event(), timing.executeAt());
        var misfire = Objects.requireNonNullElse(command.misfire(),"SKIP");
        var reentry = Objects.requireNonNullElse(command.reentry(),"SKIP");
        if (!Set.of("SKIP","ONCE").contains(misfire) || !Set.of("SKIP","ALLOW").contains(reentry)
                || !"IMMEDIATE".equals(trigger.type()) && (plan || !"READ_ONLY".equals(target.policy().effect())))
            throw new IllegalArgumentException();
        // 来源预检只读，不创建任务、不扣费、不触发调用。
        long revision = gateway.preflight(ref,target.binding(),JSON.readTree(command.input()));
        var label = target.name()+" · "+ref+" · "+target.policy().resource()+" · "+target.policy().risk();
        var constraints = Map.of("scope",plan ? "PUBLISHED" : "CAPABILITY","executorName",label,
                "binding",target.binding(),"publication",Long.toString(revision),"misfire",misfire,"reentry",reentry);
        return draft(command.conversationId(),command.messageId(),new ProposalContent(command.objective(),
                List.of("按已确认的版本和输入交付结果"),requirements(command, constraints),trigger,ref,command.input(),List.of()));
    }

    private Map<String,String> requirements(Delegation command, Map<String,String> constraints) {
        if (command.requirements() == null) return constraints;
        if ("PUBLISHED".equals(constraints.get("scope"))) throw new IllegalArgumentException();
        var result = new HashMap<>(constraints);
        var merged = TaskSpec.merge(Map.of(), command.requirements());
        if ("WORKFLOW".equals(constraints.get("scope")))
            TaskSpec.text(Map.of("input",command.input(),"requirements",merged));
        result.put("requirements", JSON.writeValueAsString(merged));
        return result;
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
        var scope = content.constraints().get("scope");
        if ("GENERATED".equals(scope)) {
            var value = request(content.input());
            var graph = value.get("plan");
            if (!plans.preview(graph,value.get("input")).equals(content.constraints().get("binding"))) throw new TaskConflict();
            var title = content.objective();
            var def = plans.create("workflows",title.substring(0,title.offsetByCodePoints(0,
                    Math.min(38,title.codePointCount(0,title.length()))))+" #"+id,graph);
            long definition = Long.parseLong((String)def.get("id"));
            plans.publish("workflows",definition,(long)def.get("version"));
            row.setRunId(plans.invoke("workflows",definition,"proposal-"+id,value.get("input")));
            proposals.recordSubmission(id,decision.revision(),decision.digest(),Long.parseLong((String)def.get("taskId")));
            return view(row);
        }
        if ("PUBLISHED".equals(scope) || "CAPABILITY".equals(scope)) {
            var ref = content.executorRef();
            var binding = content.constraints().get("binding");
            // 下线前的提案没有冻结指纹，仅保留历史查看和已提交回执。
            if (binding==null || !content.constraints().containsKey("publication")) throw new TaskConflict();
            var input = JSON.readTree(content.input());
            long revision;
            try {
                revision = gateway.preflight(ref,binding,input);
            } catch (NoSuchElementException withdrawn) {
                // 用户已持有原提案，已撤下版本属于修订冲突。
                throw new TaskConflict();
            }
            if (!Long.toString(revision).equals(content.constraints().get("publication"))) throw new TaskConflict();
            long task;
            if ("PUBLISHED".equals(scope)) {
                var target = search.resolve(ref);
                var kind = "TEAM".equals(target.kind()) ? "teams" : "workflows";
                var parts = ref.split("[:@]");
                long definition = Long.parseLong(parts[1]);
                var current = plans.get(kind,definition,null);
                int published = (int) current.get("published");
                if (!parts[2].equals(plans.get(kind,definition,published).get("id"))) throw new TaskConflict();
                task = Long.parseLong((String) current.get("taskId"));
                row.setRunId(plans.invoke(kind,definition,"proposal-"+id,JSON.convertValue(input,Map.class)));
                if (tasks.status(row.getRunId()).planVersion()!=published) throw new TaskConflict();
            } else {
                var created = new cc.guyimaple.project.babata.task.domain.entity.TaskEntity();
                created.setOwnerId(owner);
                created.setObjective(content.objective());
                created.setExecutorRef(ref);
                created.setState(TaskState.ACTIVE);
                var selected = search.resolve(ref);
                if (!binding.equals(selected.binding())) throw new TaskConflict();
                boolean manual = selected.resourceTarget() != null && selected.requiresApproval();
                // 审批等待与实际请求分别计时，重领时仅使用原快照决定操作键。
                created.setPolicySnapshot(Map.of("binding",binding,"publication",Long.toString(revision),
                        "requiresApproval",manual,"timeoutSeconds",selected.policy().timeoutSeconds() + (manual ? 600 : 0),
                        "proposal",Long.toString(id)));
                task = records.save(created).getId();
                row.setRunId(tasks.bind(task,null,content));
            }
            proposals.recordSubmission(id,decision.revision(),decision.digest(),task);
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
            // 任务允许同名，计划定义名在账户内必须唯一。
            var title = content.objective();
            var def = plans.create("workflows", title.substring(0, title.offsetByCodePoints(0,
                    Math.min(38, title.codePointCount(0, title.length())))) + " #" + id, graph);
            var version = plans.publish("workflows", Long.parseLong((String) def.get("id")), (long) def.get("version"));
            long task = Long.parseLong((String) def.get("taskId"));
            row.setRunId(tasks.bind(task, (String) version.get("id"), content));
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
            var taskId = tasks.create(connector, content.objective(), null);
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
        var selected = connectors.select(connector);
        if (selected.agentVersionId() == null) throw new TaskConflict();
        var taskId = tasks.create(connector, content.objective(), null);
        // 在首次快照前收窄工具范围，后续从任务中心手动启动也不能扩大权限。
        var task = records.findByOwnerIdAndId(owner, taskId).orElseThrow();
        // 只校验本任务实际冻结的模型修订，避免并发切换导致二次选择。
        models.forTask(Long.valueOf((String) task.getPolicySnapshot().get("modelRevisionId")));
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
        if ("ACP".equals(content.constraints().get("scope"))) return "指定设备 ACP · 使用本机权限，工程写入需本机许可";
        if ("CONTROL".equals(content.constraints().get("scope"))) return "变更任务";
        boolean capability = "CAPABILITY".equals(content.constraints().get("scope"));
        if (!capability && !"WORKFLOW".equals(content.constraints().get("scope"))) return null;
        var t = content.trigger();
        var label = switch (t.type()) {
            case "CRON" -> t.cron() + " " + t.timezone()
                    + (t.event() == null ? "" : " · 事件 " + t.event()) + " · 漏触发 " + content.constraints().get("misfire");
            case "AT" -> "单次执行 " + t.executeAt();
            case "EVENT" -> "事件 " + t.event();
            case "MANUAL" -> "手动启动";
            default -> "立即启动";
        };
        if (content.constraints().containsKey("requirements")) label += " · 要求 " + content.constraints().get("requirements");
        if (capability && cc.guyimaple.project.babata.capability.provider.BuiltinTool.isDefault(content.executorRef()))
            return label + " · 默认工具 · 重入 " + content.constraints().get("reentry");
        return label + " · 重入 " + content.constraints().get("reentry");
    }

    /** 先消除同名歧义，查询只返回摘要，控制操作固定当前版本等待用户确认。 */
    @Transactional
    public ManagementReply manage(Management command) {
        var owner = owners.currentId();
        var name = command.task();
        if (name == null || name.isBlank()) return new ManagementReply("请提供任务名称或编号。", null);
        name = name.strip();
        var state = Arrays.stream(TaskState.values()).filter(s -> s.name().equalsIgnoreCase(command.task().strip())).findFirst();
        var matches = name.matches("[1-9][0-9]{0,18}")
                ? records.findByOwnerIdAndId(owner, Long.valueOf(name)).stream().toList()
                : state.isPresent() ? records.findByOwnerIdAndStateInOrderById(owner,List.of(state.get()),
                        org.springframework.data.domain.PageRequest.of(0,3))
                : records.findTop3ByOwnerIdAndObjectiveContainingIgnoreCaseOrderByUpdateAtDescIdDesc(owner, name);
        if (matches.isEmpty()) return new ManagementReply("未找到任务，请核对编号。", null);
        if (matches.size() > 1) return new ManagementReply("存在同名或多个匹配任务，请提供编号 " +
                matches.stream().map(t -> t.getId() + " " + t.getObjective() + " " + t.getState()).collect(Collectors.joining("、")), null);
        var task = matches.getFirst();
        var id = task.getId();
        var summary = "任务 " + id + " · " + task.getObjective() + " · " + task.getState() + " · v" + task.getVersion();
        if ("HISTORY".equals(command.operation())) {
            var current = tasks.detail(id);
            var changes = revisions.findTop10ByOwnerIdAndTaskIdOrderByRevisionDesc(owner, id).reversed().stream()
                    .map(r -> "修订 " + r.getRevision() + " " + r.getSnapshot().get("state") + " "
                            + timing((Map<?,?>) r.getSnapshot().get("policy")) + " "
                            + Objects.toString(((Map<?,?>) r.getSnapshot().get("policy")).get("requirements"),"")).collect(Collectors.joining(" → "));
            var recent = tasks.history(id, 10, 0);
            var history = recent.stream().map(r -> "运行 " + r.get("runId") + " · " + r.get("state")
                    + " · 流程 " + r.get("planVersion") + " · 修订 " + r.get("triggerVersion")).collect(Collectors.joining("\n"));
            return new ManagementReply(summary + " · 下次执行 " + current.getOrDefault("nextFireAt","无")
                    + "\n" + changes + "\n" + history + report(task, recent), null);
        }
        var binding = "";
        if ("REBIND".equals(command.operation())) {
            var published = plans.latest(id);
            binding = published.get("id").toString();
            // 将即将生效的节点、映射和用量一起纳入用户核对的摘要。
            summary += "\n" + tools.jackson.databind.json.JsonMapper.builder().build()
                    .writeValueAsString(published.get("body"));
        }
        if ("CANCEL_RUN".equals(command.operation()) && (command.runId() == null
                || !command.runId().matches("[1-9][0-9]{0,18}")
                || runs.findByOwnerIdAndId(owner, Long.valueOf(command.runId()))
                .filter(run -> run.getTaskId().equals(id)).isEmpty()))
            return new ManagementReply("请提供该任务的运行编号。", null);
        var patch = "";
        var mode = Objects.requireNonNullElse(command.cursorMode(), "KEEP");
        if ("REVISE".equals(command.operation())) {
            var after = review(task, command.patch(), mode);
            patch = JSON.writeValueAsString(command.patch());
            summary += "\n原要求 " + JSON.writeValueAsString(TaskSpec.requirements(task.getPolicySnapshot()))
                    + "\n新要求 " + JSON.writeValueAsString(after);
        }
        var change = switch (command.operation()) {
            case "REVISE" -> "仅未来运行生效，游标 " + mode + "，保留回执，外部写入须重新授权";
            case "REBIND" -> "流程版本 " + task.getPolicySnapshot().get("boundVersion") + " → " + binding;
            case "RESCHEDULE" -> {
                if (!task.getPolicySnapshot().containsKey("cron") || command.cron() == null
                        || command.cron().strip().split("\\s+").length != 6) throw new IllegalArgumentException();
                yield task.getPolicySnapshot().get("cron") + " " + task.getPolicySnapshot().get("timezone")
                        + " → " + command.cron() + " " + command.timezone();
            }
            case "PAUSE" -> "暂停后续触发";
            case "RESUME" -> "恢复后续触发";
            case "STOP" -> "永久终止后续触发并请求取消在途运行";
            case "CANCEL_RUN" -> "仅取消运行 " + command.runId();
            default -> throw new IllegalArgumentException();
        };
        var trigger = "RESCHEDULE".equals(command.operation())
                ? new ProposalTrigger("CRON", command.cron(), command.timezone(), null)
                : new ProposalTrigger("MANUAL", null, null, null);
        var constraints = Map.of("scope", "CONTROL", "operation", command.operation(), "task", id.toString(),
                "patch", patch, "cursorMode", mode, "binding", binding, "version", Long.toString(task.getVersion()), "executorName", change, "run", Objects.toString(command.runId(),""));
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
            case "REVISE" -> {
                log.lockTimer(owners.currentId(), id);
                var task = records.findLockedByOwnerIdAndId(owners.currentId(), id).orElseThrow();
                if (task.getVersion() != version) throw new TaskConflict();
                var policy = task.getPolicySnapshot();
                // 提案没有执行权限，提交时再次核对冻结版本和可用性。
                var mode = data.get("cursorMode");
                var after = review(task, JSON.readValue(data.get("patch"), Map.class), mode);
                policy.put("requirements", after);
                policy.remove("grantRevision");
                if ("RESET".equals(mode)) policy.put("cursorEpoch", Long.toString(task.getTriggerVersion()+1));
                log.record(task);
                log.finishIfDue(task);
            }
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
    /** 提供有限的只读候选，模型看不到连接会话、审批摘要及凭据。 */
    public tools.jackson.databind.JsonNode discover(DiscoveryRequest request) {
        var mapper = tools.jackson.databind.json.JsonMapper.builder().build();
        var list = mapper.createArrayNode();
        for (var candidate : search.discover(request.goal())) {
            var item = list.addObject();
            item.put("ref",candidate.ref()).put("kind",candidate.kind()).put("name",candidate.name())
                    .put("description",candidate.description()).put("status",candidate.status())
                    .put("publication",candidate.publication());
            item.set("inputSchema",candidate.inputSchema());
            item.set("outputSchema",candidate.outputSchema());
            item.set("policy",mapper.valueToTree(candidate.policy()));
            if (candidate.deviceName() != null) item.put("device",candidate.deviceName());
        }
        return list;
    }


    private Map<String,Object> review(cc.guyimaple.project.babata.task.domain.entity.TaskEntity task,
                                      Map<String,Object> patch, String mode) {
        var policy = task.getPolicySnapshot();
        if (!Set.of("KEEP","RESET").contains(mode) || !Set.of(TaskState.ACTIVE,TaskState.PAUSED).contains(task.getState())) throw new TaskConflict();
        if (policy.get("boundVersion") instanceof String ref) {
            plans.validateText(versions.findByOwnerIdAndId(task.getOwnerId(), Long.valueOf(ref)).orElseThrow().getBody());
        } else if (!policy.containsKey("publication") || !policy.get("publication").equals(Long.toString(
                gateway.preflight(task.getExecutorRef(), (String)policy.get("binding"), JSON.readTree((String)policy.get("input"))))))
            throw new TaskConflict();
        var merged = TaskSpec.merge(policy, patch);
        if (policy.containsKey("boundVersion"))
            TaskSpec.text(Map.of("input",policy.get("input"),"requirements",merged));
        return merged;
    }

    private String report(cc.guyimaple.project.babata.task.domain.entity.TaskEntity task, List<Map<String,Object>> history) {
        var owner = task.getOwnerId();
        var id = task.getId();
        var operations = rows.findTop10ByOwnerIdAndTaskIdOrderBySubmittedAtDesc(owner,id).stream()
                .map(p -> p.getId() + " " + p.getContent().get("objective")).toList();
        var ledger = progress.read(id,null);
        var result = "\n要求 " + JSON.writeValueAsString(TaskSpec.snapshot(task).get("requirements"))
                + "\n进度 " + ledger.get("position") + " · 操作 " + operations
                + "\n回执与资产 " + ledger.get("namespace") + " " + ledger.get("recent");
        if (history.isEmpty()) return result + " · 尚无运行";
        // 不向会话暴露凭据、未确认的中间输出或审批参数。
        var ids = history.stream().map(r -> Long.valueOf((String) r.get("runId"))).toList();
        var pending = waits.findByOwnerIdAndRunIdInAndPhaseIn(owner,ids,List.of("PENDING")).stream()
                .map(w -> w.getPhase() + " #" + w.getId() + " 运行 " + w.getRunId()).toList();
        var latest = tasks.status(ids.getFirst());
        var completed = history.stream().filter(r -> ExecutionState.SUCCEEDED.equals(r.get("state")))
                .map(r -> Long.valueOf((String) r.get("runId"))).findFirst();
        var delivered = completed.filter(run -> !run.equals(ids.getFirst())).map(tasks::status).orElse(latest);
        var steps = tasks.steps(ids.getFirst()).stream()
                .map(s -> s.logicalStepId() + " " + s.state() + " " + Objects.toString(s.reason(),"")).toList();
        return result + "\n步骤及阻塞 " + steps + " · 待审批 " + pending + " · 用量 " + latest.usedTokens()
                + " · 审计 /api/v1/runs/" + latest.runId() + "/audit · 结果 " + delivered.runId()
                + " " + Objects.toString(delivered.text(),"暂无确认文本");
    }

    /** 沿用已验证的来源和用户身份，在独立的配置服务内检查权限。 */
    @Transactional
    public String configure(ConfigurationTurn turn) {
        return configurations.suggest(turn);
    }

    private final cc.guyimaple.project.babata.task.service.ResourceInvocations resourceInvocations;

    /** 独立于提案只读事务执行工具，调用记录由网关短事务维护。 */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public tools.jackson.databind.JsonNode resourceTool(tools.jackson.databind.JsonNode request, java.util.function.Predicate<String> allowed) {
        return resourceInvocations.tool(request, allowed);
    }

    /** 摘要由网关提供，实际投递前仍检查原始绑定和发布修订。 */
    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public tools.jackson.databind.JsonNode decideResource(long callId, boolean approved) {
        var call = gateway.inspect(callId, false);
        var decision = JSON.createObjectNode().put("approved", approved).put("digest", (String) call.get("digest"));
        var result = gateway.decide(callId, decision);
        var receipt = JSON.createObjectNode().put("id", Long.toString(callId));
        for (String key : List.of("status", "output", "errorCode"))
            if (result.get(key) != null) receipt.set(key, JSON.valueToTree(result.get(key)));
        return receipt;
    }
}
