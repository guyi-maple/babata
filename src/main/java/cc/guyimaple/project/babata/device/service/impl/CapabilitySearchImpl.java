package cc.guyimaple.project.babata.device.service.impl;

import cc.guyimaple.project.babata.model.config.ModelProperties;
import cc.guyimaple.project.babata.task.domain.enums.TaskState;
import cc.guyimaple.project.babata.capability.web.response.CapabilityCandidate;
import cc.guyimaple.project.babata.capability.domain.dto.CapabilityPolicy;
import cc.guyimaple.project.babata.agent.domain.entity.AgentConnectorEntity;
import cc.guyimaple.project.babata.agent.domain.entity.AgentDefinitionEntity;
import cc.guyimaple.project.babata.agent.domain.entity.AgentVersionEntity;
import cc.guyimaple.project.babata.device.domain.entity.DeviceCapabilityEntity;
import cc.guyimaple.project.babata.model.domain.entity.ModelConnectorEntity;
import cc.guyimaple.project.babata.model.domain.entity.ModelRevisionEntity;
import cc.guyimaple.project.babata.orchestration.domain.entity.PlanDefinitionEntity;
import cc.guyimaple.project.babata.task.domain.entity.GatewayPublicationEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskEntity;
import cc.guyimaple.project.babata.capability.provider.BuiltinTool;
import cc.guyimaple.project.babata.capability.provider.CapabilityProvider;
import cc.guyimaple.project.babata.agent.domain.repository.AgentConnectorRepository;
import cc.guyimaple.project.babata.agent.domain.repository.AgentDefinitionRepository;
import cc.guyimaple.project.babata.agent.domain.repository.AgentVersionRepository;
import cc.guyimaple.project.babata.device.domain.repository.DeviceCapabilityRepository;
import cc.guyimaple.project.babata.device.domain.repository.DeviceRepository;
import cc.guyimaple.project.babata.model.domain.repository.ModelConnectorRepository;
import cc.guyimaple.project.babata.model.domain.repository.ModelRevisionRepository;
import cc.guyimaple.project.babata.orchestration.domain.repository.PlanDefinitionRepository;
import cc.guyimaple.project.babata.orchestration.domain.repository.PlanVersionRepository;
import cc.guyimaple.project.babata.task.domain.repository.GatewayPublicationRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRepository;
import cc.guyimaple.project.babata.capability.service.CapabilitySearch;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import static cc.guyimaple.project.babata.capability.provider.CapabilityBinding.candidate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 汇总账户可见的来源、执行策略与目录发布状态，只映射白名单字段。 */
@Service
@RequiredArgsConstructor
public class CapabilitySearchImpl implements CapabilitySearch {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonNode MESSAGE = JSON.readTree("""
            {"type":"string","minLength":1,"maxLength":32000,"pattern":"\\\\S"}
            """);
    private static final JsonNode TEXT = JSON.readTree("{\"type\":\"string\"}");
    private static final JsonNode OBJECT = JSON.readTree("{\"type\":\"object\"}");
    private final ModelProperties modelProperties;
    private final OwnerContext owners;
    private final cc.guyimaple.project.babata.capability.service.resource.ResourceCatalog resources;
    private final AgentConnectorRepository agents;
    private final AgentDefinitionRepository definitions;
    private final AgentVersionRepository versions;
    private final ModelConnectorRepository models;
    private final ModelRevisionRepository revisions;
    private final DeviceRepository devices;
    private final DeviceCapabilityRepository capabilities;
    private final PlanDefinitionRepository plans;
    private final PlanVersionRepository planVersions;
    private final TaskRepository tasks;
    private final GatewayPublicationRepository publications;
    private final List<CapabilityProvider> providers;
    private final DeviceAccess access;

    /** 先按认证账户筛选，再匹配关键词并稳定截断。状态仅供规划参考。 */
    @Override
    @Transactional(readOnly = true)
    public List<CapabilityCandidate> search(String query, int limit) {
        if (limit < 1 || limit > 50 || query == null || query.length() > 128) throw new IllegalArgumentException();
        var results = catalog();
        var term = query.strip().toLowerCase(Locale.ROOT);
        return results.stream().filter(c -> String.join(" ", c.ref(), c.kind(), c.name(), c.description(),
                        Objects.toString(c.deviceName(), ""), Objects.toString(c.toolId(), ""))
                .toLowerCase(Locale.ROOT).contains(term))
                .sorted(Comparator.comparing((CapabilityCandidate c) -> !"AVAILABLE".equals(c.status()))
                        .thenComparing(c -> !c.name().equalsIgnoreCase(term))
                        .thenComparing(CapabilityCandidate::ref))
                .limit(limit).toList();
    }

    /** 按目标中的引用、名称、设备和描述匹配度排序，保留少量不可用原因。 */
    @Override
    @Transactional(readOnly = true)
    public List<CapabilityCandidate> discover(String goal) {
        if (goal == null || goal.isBlank()) throw new IllegalArgumentException();
        var text = goal.toLowerCase(Locale.ROOT);
        return catalog().stream().filter(c -> !"MODEL".equals(c.kind()))
                .filter(c -> !"RESOURCE".equals(c.kind()) || "PUBLISHED".equals(c.publication()))
                .sorted(Comparator.comparingInt((CapabilityCandidate c) -> rank(c, text))
                        .thenComparing(c -> !"AVAILABLE".equals(c.status())).thenComparing(CapabilityCandidate::ref))
                .limit(20).toList();
    }

    private int rank(CapabilityCandidate c, String text) {
        if (text.contains(c.ref().toLowerCase(Locale.ROOT))) return 0;
        if (text.contains(c.name().toLowerCase(Locale.ROOT)) || c.deviceName() != null
                && text.contains(c.deviceName().toLowerCase(Locale.ROOT))) return 1;
        var description = (c.name() + " " + c.description()).toLowerCase(Locale.ROOT);
        for (int i = 0; i+1 < description.length(); i++)
            if (text.contains(description.substring(i,i+2))) return 2;
        return 3;
    }

    /** 不返回其他账户或已经撤下的候选。 */
    @Override
    @Transactional(readOnly = true)
    public CapabilityCandidate resolve(String ref) {
        return catalog().stream().filter(c -> c.ref().equals(ref)).findFirst().orElseThrow();
    }

    private List<CapabilityCandidate> catalog() {
        var owner = owners.currentId();
        var results = new ArrayList<CapabilityCandidate>();
        // 目录只读，适配器显式声明可见性。授权与可发现性分开核验。
        BuiltinTool.catalog().values().forEach(t -> addProvider(owner, results, t, true));
        for (var provider : providers)
            if (provider.visibleTo(owner)) addProvider(owner, results, provider, false);
        var bindings = agents.findByOwnerIdOrderByCreateAtAscId(owner, Pageable.unpaged());
        addAgents(owner, bindings, results);
        addDevices(owner, bindings, results);
        addPlans(owner, results);
        results.addAll(resources.candidates());
        var published = publications.findByOwnerId(owner).stream()
                .collect(Collectors.toMap(GatewayPublicationEntity::getRef, Function.identity()));
        var refs = new HashSet<String>();
        return results.stream().map(c -> {
            if (!refs.add(c.ref())) throw new IllegalStateException("Duplicate capability reference");
            // 默认工具沿用 Agent 的内置能力，不受历史发布额度影响。
            if ("TOOL".equals(c.kind()) && BuiltinTool.isDefault(c.ref())) return c.published("DEFAULT");
            var row = published.get(c.ref());
            if (row == null) return c;
            return c.published(!row.isEnabled() ? "DISABLED" : !row.getBinding().equals(c.binding()) ? "STALE"
                    : row.getRemaining() <= 0 ? "EXHAUSTED" : "PUBLISHED");
        }).toList();
    }

    private void addProvider(long owner, List<CapabilityCandidate> results, CapabilityProvider provider, boolean builtin) {
        var d = provider.descriptor();
        var ref = builtin ? d.ref() : d.providerRef();
        results.add(candidate(owner, ref, builtin ? "TOOL" : "PROVIDER", d.code(), d.description(),
                d.inputSchema(), d.outputSchema(), builtin || provider.authorized(owner) ? "AVAILABLE" : "MISSING_PERMISSION",
                null, null, null, null, d.policy()));
    }

    private void addPlans(long owner, List<CapabilityCandidate> results) {
        var definitions = plans.findByOwnerIdAndPublishedGreaterThan(owner, 0);
        if (definitions.isEmpty()) return;
        // 仅使用发布指针指向的正文，绝不公开草稿、完整图和固定输入。
        var current = definitions.stream().collect(Collectors.toMap(PlanDefinitionEntity::getId, Function.identity()));
        var states = tasks.findAllById(definitions.stream().map(PlanDefinitionEntity::getTaskId).toList()).stream()
                .filter(t -> t.getOwnerId() == owner).collect(Collectors.toMap(TaskEntity::getId, TaskEntity::getState));
        for (var version : planVersions.currentVersions(owner)) {
            var def = current.get(version.getDefinitionId());
            if (def == null || def.getPublished() != version.getRevision()) continue;
            boolean team = "teams".equals(def.getKind());
            var ref = (team ? "team:" : "workflow:") + def.getId() + "@" + version.getId();
            var body = version.getBody();
            if (!Integer.valueOf(1).equals(body.get("schemaVersion"))) continue;
            var fields = new TreeMap<String,Object>();
            if (team || body.containsKey("planner")) fields.put("text", TEXT);
            else if (body.get("nodes") instanceof List<?> nodes) {
                for (var item : nodes) {
                    if (item instanceof Map<?,?> node && node.get("input") instanceof Map<?,?> input)
                        for (var value : input.values())
                            if (value instanceof String path && path.startsWith("${input.") && path.endsWith("}"))
                                fields.put(path.substring(8, path.length()-1),
                                        "CALL".equals(node.get("type")) ? Map.of() : TEXT);
                }
            }
            var schema = JSON.createObjectNode().put("type","object").put("additionalProperties",false);
            schema.set("properties",JSON.valueToTree(fields));
            schema.set("required",JSON.valueToTree(fields.keySet()));
            var status = states.get(def.getTaskId()) == TaskState.ACTIVE ? "AVAILABLE" : "DISABLED";
            var policy = new CapabilityPolicy("plan", ref, List.of(), "SIDE_EFFECT", "HIGH",
                    List.of(team ? "team.invoke" : "workflow.invoke"), "ASYNC", 3600, true,true,true,"QUERY_RUN");
            results.add(candidate(owner,ref,team ? "TEAM" : "WORKFLOW",def.getName(),
                    team ? "已发布团队" : "已发布工作流",schema,OBJECT,status,null,null,null,null,policy,version.getRevision()));
        }
    }

    private void addAgents(long owner, List<AgentConnectorEntity> bindings, List<CapabilityCandidate> results) {
        var modelMap = models.findByOwnerIdOrderByCreateAtAscId(owner, Pageable.unpaged()).stream()
                .collect(Collectors.toMap(ModelConnectorEntity::getId, Function.identity()));
        // 先剔除历史自动实例，再批量读取本轮需要的发布正文和模型修订。
        var metadata = definitions.findByOwnerIdOrderByCreateAtAscId(owner, Pageable.unpaged()).stream()
                .collect(Collectors.toMap(AgentDefinitionEntity::getId, Function.identity()));
        var visible = bindings.stream().filter(b -> b.getAgentVersionId() != null)
                .filter(b -> metadata.containsKey(b.getAgentId()))
                .filter(b -> !b.isAutomatic() || b.getAgentVersionId().equals(metadata.get(b.getAgentId()).getCurrentVersionId()))
                .toList();
        var ids = visible.stream().map(AgentConnectorEntity::getAgentVersionId).collect(Collectors.toSet());
        var published = ids.isEmpty() ? Map.<Long, AgentVersionEntity>of() : versions.findAllById(ids).stream()
                .filter(v -> v.getOwnerId() == owner).collect(Collectors.toMap(AgentVersionEntity::getId, Function.identity()));
        // 内部助手共用运行时模型；仅检查凭据存在性，禁止返回地址、密文及系统指令。
        var revisionIds = new HashSet<Long>();
        modelMap.values().forEach(m -> revisionIds.add(m.getRevisionId()));
        var ready = revisionIds.isEmpty() ? Map.<Long, Long>of() : revisions.findAllById(revisionIds).stream()
                .filter(r -> r.getOwnerId() == owner && r.getApiKeyCiphertext() != null && modelProperties.getAllowedBaseUrls().contains(r.getBaseUrl()))
                .collect(Collectors.toMap(ModelRevisionEntity::getId, ModelRevisionEntity::getConnectorId));
        for (var m : modelMap.values()) {
            var status = modelStatus(m, ready, m.getRevisionId());
            var ref = "model:" + m.getId() + "@" + m.getRevisionId();
            results.add(candidate(owner,ref,"MODEL",m.getName(),"文本模型推理",TEXT,TEXT,status,null,null,null,null,
                    new CapabilityPolicy("model",ref,List.of(),"INFERENCE","MEDIUM",List.of("model.invoke"),
                            "SYNC",90,false,false,false,"DEPENDENCY_ONLY")));
        }
        boolean enabled = modelMap.values().stream().anyMatch(ModelConnectorEntity::isEnabled);
        boolean available = modelMap.values().stream()
                .anyMatch(m -> "AVAILABLE".equals(modelStatus(m, ready, m.getRevisionId())));
        for (var binding : visible) {
            var version = published.get(binding.getAgentVersionId());
            var definition = metadata.get(binding.getAgentId());
            if (version == null || !version.getAgentId().equals(definition.getId())) continue;
            var purpose = Objects.toString(definition.getDescription(), "").strip();
            var status = binding.isEnabled() && enabled ? (available ? "AVAILABLE" : "MISSING_CREDENTIAL") : "DISABLED";
            var ref = "agent-connector:" + binding.getId() + "@1";
            results.add(candidate(owner,ref,"AGENT",binding.getName(),purpose.isEmpty() ? "内置智能体文本对话" : purpose,
                    MESSAGE,TEXT,status,null,null,null,null,new CapabilityPolicy("agent",ref,List.of(),"INFERENCE",
                            "MEDIUM",List.of("agent.run","model.invoke"),"ASYNC",3600,true,true,true,"QUERY_RUN"),
                    version.getId(),binding.getUpdateAt()));
        }
    }

    private String modelStatus(ModelConnectorEntity model, Map<Long, Long> ready, Long revision) {
        if (model == null || !model.isEnabled()) return "DISABLED";
        return model.getId().equals(ready.get(revision)) ? "AVAILABLE" : "MISSING_CREDENTIAL";
    }

    private void addDevices(long owner, List<AgentConnectorEntity> bindings, List<CapabilityCandidate> results) {
        var instances = access.instances(owner);
        if (instances.isEmpty()) return;
        var declared = capabilities.findByOwnerId(owner).stream().filter(DeviceCapabilityEntity::isDeclared)
                .collect(Collectors.groupingBy(DeviceCapabilityEntity::getDeviceId,
                        Collectors.toMap(DeviceCapabilityEntity::getScope, DeviceCapabilityEntity::getGeneration)));
        var local = bindings.stream().filter(b -> b.getDeviceConnectorId() != null)
                .collect(Collectors.groupingBy(AgentConnectorEntity::getDeviceConnectorId));
        for (var device : devices.findByOwnerIdOrderById(owner)) {
            var instance = instances.get(device.getId());
            if (instance == null || device.isRevoked()) continue;
            var id = device.getId().toString();
            var revision = instance.getVersion().toString();
            var generations = declared.getOrDefault(device.getId(), Map.of());
            var scopes = generations.keySet();
            var state = !instance.isEnabled() ? "DISABLED" : access.online(device) ? "AVAILABLE" : "OFFLINE";
            for (var scope : scopes) {
                if (scope.startsWith("acp.")) continue;
                var op = DeviceTools.OPERATIONS.get(scope);
                var ref = "device:" + id + ":" + scope;
                results.add(candidate(owner,ref,"DEVICE",scope,op == null ? "设备自定义操作" : op.description(),
                        op == null ? OBJECT : JSON.readTree(op.schema()),OBJECT,state,id,device.getName(),revision,scope,
                        new CapabilityPolicy("device",ref,List.of(),"SIDE_EFFECT","HIGH",List.of("device.invoke",scope),
                                "SYNC",30,false,false,false,"MANUAL"),device.getSessionId(),generations.get(scope)));
            }
            // ACP 仅通过显式绑定发现，撤下工具后保留诊断状态，不能降级成普通设备操作。
            for (var binding : local.getOrDefault(device.getId(), List.of())) {
                var scope = "acp." + binding.getToolId() + "@1";
                var status = !binding.isEnabled() ? "DISABLED" :
                        !AcpGateway.supports(scope) || !scopes.contains(scope) ? "TOOL_MISSING" : state;
                var ref = "agent-connector:" + binding.getId() + "@1";
                results.add(candidate(owner,ref,"LOCAL_ACP",binding.getName(),"本地 ACP 文本对话，仅支持文本轮次",
                        MESSAGE,TEXT,status,id,device.getName(),revision,binding.getToolId(),
                        new CapabilityPolicy("acp","device:"+id+":"+scope,List.of(),"SIDE_EFFECT","HIGH",
                                List.of("agent.run","device.invoke",scope),"ASYNC",3600,false,true,true,"QUERY_RUN"),
                        device.getSessionId(),generations.get(scope),binding.getUpdateAt()));
            }
        }
    }
    /** 批量解析计划引用，避免逐节点重建目录。 */
    @Override
    @Transactional(readOnly = true)
    public List<CapabilityCandidate> resolveAll(Set<String> refs) {
        return catalog().stream().filter(c -> refs.contains(c.ref())).toList();
    }

}
