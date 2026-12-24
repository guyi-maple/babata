package cc.guyimaple.project.babata.orchestration.service.impl;

import cc.guyimaple.project.babata.capability.service.PlanCall;
import cc.guyimaple.project.babata.capability.service.CapabilityDispatcher;
import cc.guyimaple.project.babata.common.OffsetPage;
import cc.guyimaple.project.agent.domain.entity.AgentVersionEntity;
import cc.guyimaple.project.babata.model.domain.entity.ModelConnectorEntity;
import cc.guyimaple.project.babata.model.domain.entity.ModelRevisionEntity;
import cc.guyimaple.project.agent.domain.repository.AgentVersionRepository;
import cc.guyimaple.project.babata.model.domain.repository.ModelConnectorRepository;
import cc.guyimaple.project.babata.model.domain.repository.ModelRevisionRepository;
import cc.guyimaple.project.babata.domain.task.*;
import cc.guyimaple.project.babata.task.service.PlanService;
import cc.guyimaple.project.babata.orchestration.*;
import cc.guyimaple.project.babata.orchestration.domain.entity.*;
import cc.guyimaple.project.babata.orchestration.domain.repository.*;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import cc.guyimaple.project.babata.task.ModelSnapshot;
import cc.guyimaple.project.babata.task.domain.entity.*;
import cc.guyimaple.project.babata.task.domain.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

import static cc.guyimaple.project.babata.orchestration.PlanCompiler.*;

/** 发布受限图计划，启动时重新检查权限并冻结具体执行版本。 */
@Service
@RequiredArgsConstructor
@Transactional
public class PlanServiceImpl implements PlanService, OrchestrationProvider {
    private final OwnerContext owners;
    private final FlowGramSubmission flowGram;
    private final PlanDefinitionRepository definitions;
    private final PlanVersionRepository versions;
    private final TaskRepository tasks;
    private final TaskRunRepository runs;
    private final TaskStepRepository steps;
    private final cc.guyimaple.project.agent.domain.repository.AgentConnectorRepository instances;
    private final AgentVersionRepository agents;
    private final ModelConnectorRepository connectors;
    private final ModelRevisionRepository revisions;
    private final CapabilityDispatcher capabilities;

    /** 静态图、动态计划与团队共享持久 DAG 执行器。 */
    @Override
    public String strategy() {
        return "DURABLE_DAG";
    }

    /** 按不可变版本标识校验所有候选引用并列出拓扑节点。 */
    @Override
    @Transactional(readOnly = true)
    public List<PlanNode> compile(long owner, String ref) {
        if (owner != owners.currentId()) throw new NoSuchElementException();
        var version = versions.findByOwnerIdAndId(owner, Long.parseLong(ref)).orElseThrow();
        var definition = definitions.findById(version.getDefinitionId()).orElseThrow();
        var plan = resolve(owner, definition.getId(), definition.getKind(), version.getBody(), null);
        return plan.stream().map(n -> new PlanNode((String) n.get("id"),
                (String) n.getOrDefault("ref", n.get("type")), List.copyOf(object(n.get("parents")).keySet()))).toList();
    }

    /** 新定义持有独立任务，暂停沿用统一任务入口。 */
    @Override
    public Map<String, Object> create(String kind, String name, Map<String, Object> body) {
        if (name.isBlank() || name.length() > 100) throw new IllegalArgumentException();
        var owner = owners.currentId();
        var task = createTask(kind, name, owner);
        var def = new PlanDefinitionEntity();
        def.setOwnerId(owner);
        def.setName(name);
        def.setTaskId(task.getId());
        def.setKind(kind);
        def.setBody(body);
        return view(definitions.saveAndFlush(def));
    }

    private TaskEntity createTask(String kind, String name, Long owner) {
        var task = new TaskEntity();
        task.setOwnerId(owner);
        task.setObjective(name);
        task.setExecutorRef(kind);
        task.setPolicySnapshot(Map.of("autonomy", "L1"));
        task.setState(TaskState.ACTIVE);
        return tasks.save(task);
    }

    private PlanDefinitionEntity locked(String kind, long id, long version) {
        var def = definitions.findLockedByOwnerIdAndKindAndId(owners.currentId(), kind, id).orElseThrow();
        if (def.getVersion() != version) throw new TaskConflict();
        return def;
    }

    /** 只替换草稿正文，不修改历史版本和活跃运行。 */
    @Override
    public Map<String, Object> save(String kind, long id, long version, Map<String, Object> body) {
        var def = locked(kind, id, version);
        def.setBody(body);
        return view(definitions.saveAndFlush(def));
    }

    /** 先验证完整图和候选权限，再冻结版本并为团队开通受限调用额度。 */
    @Override
    public Map<String, Object> publish(String kind, long id, long version) {
        var def = locked(kind, id, version);
        if (tasks.findByOwnerIdAndId(def.getOwnerId(), def.getTaskId()).orElseThrow()
                .getPolicySnapshot().containsKey("boundVersion")) validateText(def.getBody());
        // 原生画布版本只冻结文档，禁止借发布创建工具授权或进入持久 DAG 调度器。
        List<Map<String, Object>> nodes;
        if ("workflows".equals(kind) && Integer.valueOf(2).equals(def.getBody().get("schemaVersion"))) {
            FlowGramDocument.validate(def.getBody());
            nodes = List.of();
        } else {
            nodes = resolve(def.getOwnerId(), id, kind, def.getBody(), null);
        }
        var row = new PlanVersionEntity();
        row.setOwnerId(def.getOwnerId());
        row.setDefinitionId(id);
        row.setBody(def.getBody());
        row.setRevision(def.getPublished() + 1);
        boolean team = "teams".equals(kind);
        boolean creative = nodes.stream().anyMatch(this::creative);
        boolean asr = nodes.stream().anyMatch(n -> "asr.transcribe@1".equals(n.get("ref")));
        if (creative && asr) throw new IllegalArgumentException();
        if (team || creative || asr) {
            row.setGrantId(capabilities.registerPlan(id, row.getRevision(),
                    team ? "team.invoke" : creative ? "creative.render" : "asr.transcribe"));
        }
        versions.save(row);
        def.setPublished(row.getRevision());
        definitions.flush();
        return published(row);
    }

    /** 读取当前草稿或指定修订版，禁止跨类型访问。 */
    @Override
    public Map<String, Object> get(String kind, long id, Integer revision) {
        var def = definitions.findLockedByOwnerIdAndKindAndId(owners.currentId(), kind, id).orElseThrow();
        return revision == null ? view(def) : published(versions.findByOwnerIdAndDefinitionIdAndRevision(
                def.getOwnerId(), id, revision).orElseThrow());
    }

    /** 仅加载当前页的定义，无需逐条读取发布版本。 */
    @Override
    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(String kind, int limit, int offset) {
        return definitions.findByOwnerIdAndKindOrderById(owners.currentId(), kind, new OffsetPage(limit, offset))
                .stream().map(this::view).toList();
    }

    private Map<String, Object> view(PlanDefinitionEntity def) {
        return Map.of("id", def.getId().toString(), "name", def.getName(), "version", def.getVersion(),
                "taskId", def.getTaskId().toString(), "published", def.getPublished(), "body", def.getBody());
    }

    private Map<String, Object> published(PlanVersionEntity version) {
        return Map.of("id", version.getId().toString(), "revision", version.getRevision(),
                "definitionId", version.getDefinitionId().toString(), "body", version.getBody());
    }

    /** 锁定定义与任务，先重放幂等键，再校验长期任务、输入和执行额度。 */
    @Override
    public long invoke(String kind, long id, String key, Map<String, Object> input) {
        if (key.isBlank() || key.length() > 128) throw new IllegalArgumentException();
        var owner = owners.currentId();
        var def = definitions.findLockedByOwnerIdAndKindAndId(owner, kind, id).orElseThrow();
        var task = tasks.findLockedByOwnerIdAndId(owner, def.getTaskId()).orElseThrow();
        // 已确认的任务只能用绑定的输入和版本运行，画布发布不改变持续授权。
        if (task.getPolicySnapshot().containsKey("boundVersion")) {
            if (!Map.of("text", task.getPolicySnapshot().get("input")).equals(input)) throw new TaskConflict();
            return launchBound(task, "PLAN:" + key, Instant.now(), false);
        }
        var previous = runs.findByOwnerIdAndTaskIdAndTriggerKey(owner, task.getId(), "PLAN:" + key);
        // 先按幂等键定位首次提交的修订号，重新发布不能改变同一请求的执行图。
        if (previous.isPresent() && !"flowgram".equals(previous.get().getVersionSnapshot().get("kind"))) {
            if (!digest(input).equals(previous.get().getRequestHash())) throw new TaskConflict();
            return previous.get().getId();
        }
        var revision = previous.map(r -> Math.toIntExact(r.getPlanVersion())).orElse(def.getPublished());
        if (revision == 0) throw new TaskConflict();
        var version = versions.findByOwnerIdAndDefinitionIdAndRevision(owner, id, revision).orElseThrow();
        if ("workflows".equals(kind) && Integer.valueOf(2).equals(version.getBody().get("schemaVersion"))) {
            return flowGram.submit(task, version, key, input, previous).getId();
        }
        return enqueue(task, version, "PLAN:" + key, input, Instant.now(), false, false);
    }

    /** 预检所有节点，禁止将本地进程或带工具的图伪装成文本委派。 */
    public void validateText(Map<String,Object> body) {
        var plan = resolve(owners.currentId(), 0, "workflows", body, null);
        if (body.containsKey("planner") || !object(body.get("policy")).containsKey("tokenBudget")
                || plan.stream().anyMatch(node -> !"AGENT".equals(node.get("type"))
                || !node.get("ref").toString().startsWith("agent-connector:")
                || Boolean.TRUE.equals(object(node.get("model")).get("localAcp"))
                || node.get("path").toString().startsWith("input.") && !"input.text".equals(node.get("path"))))
            throw new TaskConflict();
    }

    /** 先重放已接收的触发键，候选失效时允许调度器提交本次时钟推进。 */
    @Transactional(noRollbackFor = {TaskConflict.class, NoSuchElementException.class})
    public long launchBound(TaskEntity task, String key, Instant now, boolean overlap) {
        var owner = task.getOwnerId();
        var prior = runs.findByOwnerIdAndTaskIdAndTriggerKey(owner, task.getId(), key);
        if (prior.isPresent()) return prior.get().getId();
        var policy = task.getPolicySnapshot();
        var version = versions.findByOwnerIdAndId(owner, Long.valueOf((String) policy.get("boundVersion"))).orElseThrow();
        return enqueue(task, version, key, Map.of("text", policy.get("input")), now, overlap, true);
    }

    private long enqueue(TaskEntity task, PlanVersionEntity version, String triggerKey, Map<String,Object> input,
                         Instant now, boolean overlap, boolean bound) {
        var owner = task.getOwnerId();
        var id = version.getDefinitionId();
        var kind = task.getExecutorRef();
        if (input.size() > 64 || input.values().stream()
                .anyMatch(v -> !(v instanceof String s) || s.isBlank() || s.length() > 32000 || s.indexOf(0) >= 0))
            throw new IllegalArgumentException();
        var hash = digest(input);
        if (task.getState() != TaskState.ACTIVE ||
                !overlap && runs.findFirstByOwnerIdAndTaskIdAndStateNotIn(owner, task.getId(), Set.of(
                        ExecutionState.SUCCEEDED, ExecutionState.CANCELLED, ExecutionState.FAILED)).isPresent())
            throw new TaskConflict();
        boolean team = "teams".equals(kind);
        if (team && !input.keySet().equals(Set.of("text"))) throw new IllegalArgumentException();
        var plan = resolve(owner, id, kind, version.getBody(), team ? (String) input.get("text") : null);
        var fields = new HashSet<String>();
        for (var node : plan) {
            if (node.get("path") instanceof String path && path.startsWith("input.")) fields.add(path.substring(6));
        }
        if (!fields.equals(input.keySet())) throw new IllegalArgumentException();
        var policy = new HashMap<>(object(version.getBody().get("policy")));
        policy.put("mode", "SYNC");
        policy.put("definitionId", Long.toString(id));
        policy.put("revision", version.getRevision());
        if (version.getGrantId() != null) policy.put("grantId", version.getGrantId().toString());
        var run = new TaskRunEntity();
        run.setOwnerId(owner);
        run.setTaskId(task.getId());
        run.setPlanVersion(version.getRevision());
        run.setTriggerKey(triggerKey);
        run.setRequestHash(hash);
        run.setGraphReady(true);
        run.setState(ExecutionState.QUEUED);
        // 所有分支共享同一运行预算，重试不会重置余额。
        if (policy.get("tokenBudget") instanceof Number budget) run.setTokenBudget(budget.longValue());
        run.setDeadline(now.plusSeconds(limit(policy, "timeoutSeconds", 3600, 3600)));
        var snapshot = new HashMap<String,Object>(Map.of("kind", kind, "versionId", version.getId().toString(), "policy", policy,
                "plan", plan, "input", input, "exit", plan.getLast().get("id"),
                "maxParallel", limit(policy, "maxParallel", 2, 8), "capabilityRefs", policy.getOrDefault("allow", List.of())));
        if (version.getBody().containsKey("planner")) {
            // 所有规划、评估及文本步骤均禁用隐式工具，渲染只走独立的版本授权。
            policy.put("textOnly", true);
            snapshot.put("dynamic",version.getBody());
            snapshot.put("exit","result");
        }
        if (bound) {
            // 只传递本次授权范围，不从随后发布的定义继承新权限。
            policy.put("textOnly", true);
            snapshot.put("triggerVersion", task.getTriggerVersion());
            snapshot.put("trigger", task.getPolicySnapshot());
        }
        run.setVersionSnapshot(snapshot);
        runs.save(run);
        var calls = new ArrayList<PlanCall>();
        if (team) calls.add(new PlanCall(version.getGrantId(),"team.invoke",id,version.getRevision(),"team:"+run.getId()));
        for (var node : plan) {
            if (node.containsKey("grant")) {
                long child = Long.parseLong(node.get("ref").toString().split("[:@]")[1]);
                calls.add(new PlanCall(Long.parseLong((String)node.get("grant")),"team.invoke",child,
                        (int)node.get("revision"),"team:"+run.getId()+":"+node.get("id")));
            }
        }
        if (!calls.isEmpty()) capabilities.acceptPlans(run.getId(),calls);
        return run.getId();
    }

    private String digest(Map<String, Object> input) {
        try {
            var bytes = tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(new TreeMap<>(input));
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private boolean creative(Map<String,Object> node) {
        return FILES.containsKey(node.getOrDefault("ref",""));
    }

    private List<Map<String,Object>> team(Long owner,long root,Map<String,Object> body,String text) {
        var loaded = new HashMap<String,PlanVersionEntity>();
        var layer = List.of(body);
        // 每层一次批量加载，不随同层成员数增加查询次数。
        for (int depth=0; depth<4 && !layer.isEmpty(); depth++) {
            var ids = layer.stream().flatMap(b -> PlanCompiler.compile(b,true,text).stream())
                    .filter(n -> "TEAM".equals(n.get("type")) && !loaded.containsKey(n.get("ref")))
                    .map(n -> Long.valueOf(n.get("ref").toString().split("@")[1])).collect(Collectors.toSet());
            if (ids.isEmpty()) break;
            if (ids.size()+loaded.size()>64) throw new IllegalArgumentException();
            var children = versions.findAllById(ids);
            if (children.size()!=ids.size()) throw new IllegalArgumentException();
            for (var v : children) {
                if (!owner.equals(v.getOwnerId()) || !v.getBody().containsKey("members")) throw new IllegalArgumentException();
                loaded.put("team:"+v.getDefinitionId()+"@"+v.getId(),v);
            }
            layer = children.stream().map(PlanVersionEntity::getBody).toList();
        }
        return TeamGraph.expand(root,body,text,loaded);
    }

    private List<Map<String, Object>> resolve(Long owner, long root, String kind, Map<String, Object> body, String text) {
        var plan = "teams".equals(kind) ? team(owner,root,body,text) : PlanCompiler.compile(body,false,text);
        var allow = (List<?>) object(body.get("policy")).getOrDefault("allow", List.of());
        if ("teams".equals(kind) && allow.contains("mock.write@1"))
            throw new AccessDeniedException("Read-only delegation");
        // 每一层去重后批量读取，所有节点共享同一份版本和模型查询结果。
        var refs = plan.stream().filter(n -> "AGENT".equals(n.get("type")))
                .map(n -> n.get("ref").toString()).collect(Collectors.toSet());
        if (refs.isEmpty()) return plan;
        var instanceIds = refs.stream().filter(r -> r.startsWith("agent-connector:"))
                .map(r -> Long.valueOf(r.substring("agent-connector:".length(), r.indexOf('@')))).collect(Collectors.toSet());
        var targets = new HashMap<String,Long>();
        if (!instanceIds.isEmpty()) {
            for (var c : instances.findAllById(instanceIds)) {
                if (!owner.equals(c.getOwnerId()) || !c.isEnabled()) throw new NoSuchElementException();
                targets.put("agent-connector:" + c.getId() + "@1", c.getAgentVersionId());
            }
            if (targets.size() != instanceIds.size()) throw new NoSuchElementException();
        }
        var ids = refs.stream().filter(r -> r.startsWith("agent:")).map(r -> Long.valueOf(r.split("@")[1]))
                .collect(Collectors.toSet());
        targets.values().stream().filter(Objects::nonNull).forEach(ids::add);
        var members = new HashMap<String,AgentVersionEntity>();
        if (!ids.isEmpty()) {
            var byId = agents.findAllById(ids).stream().filter(a -> owner.equals(a.getOwnerId()))
                    .collect(Collectors.toMap(AgentVersionEntity::getId, Function.identity()));
            if (byId.size() != ids.size()) throw new NoSuchElementException();
            byId.values().forEach(a -> members.put("agent:" + a.getAgentId() + "@" + a.getId(), a));
            targets.forEach((ref, version) -> { if (version != null) members.put(ref, byId.get(version)); });
        }
        var modelIds = members.values().stream().map(AgentVersionEntity::getModelConnectorId).collect(Collectors.toSet());
        var models = (modelIds.isEmpty() ? List.<ModelConnectorEntity>of() : connectors.findAllById(modelIds)).stream().filter(m -> owner.equals(m.getOwnerId()) && m.isEnabled())
                .collect(Collectors.toMap(ModelConnectorEntity::getId, Function.identity()));
        if (models.size() != modelIds.size()) throw new TaskConflict();
        var revisionIds = members.values().stream().map(AgentVersionEntity::getModelRevisionId).collect(Collectors.toSet());
        var configs = (revisionIds.isEmpty() ? List.<ModelRevisionEntity>of() : revisions.findAllById(revisionIds)).stream()
                .filter(r -> owner.equals(r.getOwnerId()) && r.getApiKeyCiphertext() != null)
                .collect(Collectors.toMap(ModelRevisionEntity::getId, Function.identity()));
        if (configs.size() != revisionIds.size()) throw new TaskConflict();
        return plan.stream().map(node -> {
            if (!"AGENT".equals(node.get("type"))) return node;
            if (targets.containsKey(node.get("ref")) && targets.get(node.get("ref")) == null) {
                if (body.containsKey("tokenBudget") || object(body.get("policy")).containsKey("tokenBudget"))
                    throw new TaskConflict();
                Map<String,Object> local = new HashMap<>(node);
                local.put("model", Map.of("localAcp", true));
                return local;
            }
            var agent = Optional.ofNullable(members.get(node.get("ref"))).orElseThrow();
            var model = models.get(agent.getModelConnectorId());
            Map<String, Object> fixed = new HashMap<>(node);
            fixed.put("model", ModelSnapshot.of(model, configs.get(agent.getModelRevisionId())));
            return fixed;
        }).toList();
    }

    /** 从冻结计划恢复调用树，用一次步骤查询补齐运行状态。 */
    @Override
    @Transactional(readOnly = true)
    public List<Map<String, Object>> tree(long runId) {
        var owner = owners.currentId();
        var run = runs.findByOwnerIdAndId(owner, runId).filter(r -> r.getGraphReady() != null).orElseThrow();
        var actual = steps.findByOwnerIdAndRunIdOrderById(owner, runId).stream()
                .collect(Collectors.toMap(TaskStepEntity::getLogicalStepId, Function.identity()));
        var snapshot = run.getVersionSnapshot();
        var plan = ((List<?>) snapshot.get("plan")).stream().map(PlanCompiler::object).toList();
        if (snapshot.containsKey("dynamic")) {
            try {
                plan = DynamicPlan.build(snapshot,actual);
            } catch (RuntimeException invalid) {
                // 非法模型输出仍允许查看已经执行过的步骤。
                plan = actual.values().stream().map(row -> Map.<String,Object>of("id",row.getLogicalStepId(),
                        "type","AGENT","ref",row.getExecutorRef(),"parents",Map.of())).toList();
            }
        }
        return plan.stream().map(node -> {
            var step = actual.get(node.get("id"));
            return Map.<String, Object>of("id", node.get("id"), "type", node.get("type"),
                    "executor", node.getOrDefault("ref", node.get("type")), "parents", object(node.get("parents")).keySet(),
                    "confirmation", snapshot.containsKey("dynamic") && "USER_INPUT".equals(node.get("ref"))
                            && step != null && step.getStatus()==ExecutionState.WAITING_EVENT ? node.get("prompt") : "",
                    "state", step == null ? "BLOCKED" : step.getStatus().name(), "attempts", step == null ? 0 : step.getAttemptNo());
        }).toList();
    }
    /** 锁定定义，防止确认时读取到未核对的后续发布版本。 */
    public Map<String,Object> latest(long task) {
        var owner = owners.currentId();
        var def = definitions.findLockedByOwnerIdAndKindAndTaskId(owner, "workflows", task).orElseThrow();
        var version = versions.findByOwnerIdAndDefinitionIdAndRevision(owner, def.getId(), def.getPublished()).orElseThrow();
        validateText(version.getBody());
        return published(version);
    }

}
