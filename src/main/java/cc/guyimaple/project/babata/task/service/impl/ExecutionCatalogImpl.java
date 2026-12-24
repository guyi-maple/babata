package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.device.service.impl.DeviceCatalog;
import cc.guyimaple.project.babata.capability.service.ExecutionCatalog;

import cc.guyimaple.project.babata.model.config.ModelProperties;
import cc.guyimaple.project.babata.task.domain.enums.TaskState;
import cc.guyimaple.project.babata.capability.domain.dto.CapabilityCandidate;
import cc.guyimaple.project.babata.capability.domain.dto.CapabilityPolicy;
import cc.guyimaple.project.babata.agent.domain.entity.AgentConnectorEntity;
import cc.guyimaple.project.babata.agent.domain.entity.AgentDefinitionEntity;
import cc.guyimaple.project.babata.agent.domain.entity.AgentVersionEntity;
import cc.guyimaple.project.babata.model.domain.entity.ModelConnectorEntity;
import cc.guyimaple.project.babata.model.domain.entity.ModelRevisionEntity;
import cc.guyimaple.project.babata.orchestration.domain.entity.PlanDefinitionEntity;
import cc.guyimaple.project.babata.task.domain.entity.GatewayPublicationEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskEntity;
import cc.guyimaple.project.babata.capability.provider.BuiltinTool;
import cc.guyimaple.project.babata.agent.domain.repository.AgentConnectorRepository;
import cc.guyimaple.project.babata.agent.domain.repository.AgentDefinitionRepository;
import cc.guyimaple.project.babata.agent.domain.repository.AgentVersionRepository;
import cc.guyimaple.project.babata.model.domain.repository.ModelConnectorRepository;
import cc.guyimaple.project.babata.model.domain.repository.ModelRevisionRepository;
import cc.guyimaple.project.babata.orchestration.domain.repository.PlanDefinitionRepository;
import cc.guyimaple.project.babata.orchestration.domain.repository.PlanVersionRepository;
import cc.guyimaple.project.babata.task.domain.repository.GatewayPublicationRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRepository;
import static cc.guyimaple.project.babata.capability.provider.CapabilityBinding.candidate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 集中读取任务侧的发布授权、设备、智能体和流程快照。 */
@Service
@RequiredArgsConstructor
public class ExecutionCatalogImpl implements ExecutionCatalog {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonNode MESSAGE = JSON.readTree("""
            {"type":"string","minLength":1,"maxLength":32000,"pattern":"\\\\S"}
            """);
    private static final JsonNode TEXT = JSON.readTree("{\"type\":\"string\"}");
    private static final JsonNode OBJECT = JSON.readTree("{\"type\":\"object\"}");
    private final ModelProperties modelProperties;
    private final AgentConnectorRepository agents;
    private final AgentDefinitionRepository definitions;
    private final AgentVersionRepository versions;
    private final ModelConnectorRepository models;
    private final ModelRevisionRepository revisions;
    private final DeviceCatalog devices;
    private final PlanDefinitionRepository plans;
    private final PlanVersionRepository planVersions;
    private final TaskRepository tasks;
    private final GatewayPublicationRepository publications;



    /** 追加当前账户的执行来源，批量匹配授权并校验引用唯一性。 */
    @Override
    public List<CapabilityCandidate> complete(long owner, List<CapabilityCandidate> results) {
        var bindings = agents.findByOwnerIdOrderByCreateAtAscId(owner, Pageable.unpaged());
        addAgents(owner, bindings, results);
        devices.append(owner, bindings, results);
        addPlans(owner, results);
        var published = publications.findByOwnerId(owner).stream()
                .collect(Collectors.toMap(GatewayPublicationEntity::getRef, Function.identity()));
        var refs = new HashSet<String>();
        return results.stream().map(c -> {
            if (!refs.add(c.ref())) throw new IllegalStateException("Duplicate capability reference");
            // 默认工具沿用 Agent 的内置能力。
            if ("TOOL".equals(c.kind()) && BuiltinTool.isDefault(c.ref())) return c.published("DEFAULT");
            var row = published.get(c.ref());
            if (row == null) return c;
            return c.published(!row.isEnabled() ? "DISABLED" : !row.getBinding().equals(c.binding()) ? "STALE"
                    : "PUBLISHED");
        }).toList();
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

}
