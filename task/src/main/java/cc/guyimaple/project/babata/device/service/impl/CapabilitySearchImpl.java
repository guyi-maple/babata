package cc.guyimaple.project.babata.device.service.impl;

import cc.guyimaple.project.agent.domain.entity.*;
import cc.guyimaple.project.agent.domain.repository.*;
import cc.guyimaple.project.babata.capability.BuiltinTool;
import cc.guyimaple.project.babata.capability.CapabilityCandidate;
import cc.guyimaple.project.babata.capability.service.CapabilitySearch;
import cc.guyimaple.project.babata.device.domain.entity.*;
import cc.guyimaple.project.babata.device.domain.repository.*;
import cc.guyimaple.project.babata.model.domain.entity.*;
import cc.guyimaple.project.babata.model.domain.repository.*;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 聚合任务进程可见的模型、已发布 Agent 与设备声明。只映射白名单字段，不下发调用。 */
@Service
@RequiredArgsConstructor
public class CapabilitySearchImpl implements CapabilitySearch {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonNode TEXT = JSON.readTree("{\"type\":\"string\"}");
    private static final JsonNode OBJECT = JSON.readTree("{\"type\":\"object\"}");
    @org.springframework.beans.factory.annotation.Value("${babata.models.allowed-base-urls}")
    private Set<String> allowed;
    private final OwnerContext owners;
    private final AgentConnectorRepository agents;
    private final AgentDefinitionRepository definitions;
    private final AgentVersionRepository versions;
    private final ModelConnectorRepository models;
    private final ModelRevisionRepository revisions;
    private final DeviceRepository devices;
    private final DeviceCapabilityRepository capabilities;
    private final DeviceAccess access;

    /** 先按认证账户筛选，再匹配关键词并稳定截断。状态仅供规划参考。 */
    @Override
    @Transactional(readOnly = true)
    public List<CapabilityCandidate> search(String query, int limit) {
        if (limit < 1 || limit > 50 || query == null || query.length() > 128) throw new IllegalArgumentException();
        var owner = owners.currentId();
        var results = new ArrayList<CapabilityCandidate>();
        // 复用静态描述，避免调用带首次注册逻辑的工具列表接口。
        for (var tool : BuiltinTool.catalog().values()) {
            var d = tool.descriptor();
            results.add(new CapabilityCandidate(d.code() + "@" + d.version(), "TOOL", d.code(), d.description(),
                    d.inputSchema().deepCopy(), d.outputSchema().deepCopy(), "AVAILABLE", List.of(), null, null, null, null));
        }
        var bindings = agents.findByOwnerIdOrderByCreateAtAscId(owner, Pageable.unpaged());
        addAgents(owner, bindings, results);
        addDevices(owner, bindings, results);

        var term = query.strip().toLowerCase(Locale.ROOT);
        return results.stream().filter(c -> String.join(" ", c.ref(), c.kind(), c.name(), c.description(),
                        Objects.toString(c.deviceName(), ""), Objects.toString(c.toolId(), ""))
                .toLowerCase(Locale.ROOT).contains(term))
                .sorted(Comparator.comparing((CapabilityCandidate c) -> !"AVAILABLE".equals(c.status()))
                        .thenComparing(c -> !c.name().equalsIgnoreCase(term))
                        .thenComparing(CapabilityCandidate::ref))
                .limit(limit).toList();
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
        // 历史绑定使用自己的模型修订；仅检查凭据存在性，禁止返回地址、密文及系统指令。
        var revisionIds = new HashSet<Long>();
        modelMap.values().forEach(m -> revisionIds.add(m.getRevisionId()));
        published.values().forEach(v -> revisionIds.add(v.getModelRevisionId()));
        var ready = revisionIds.isEmpty() ? Map.<Long, Long>of() : revisions.findAllById(revisionIds).stream()
                .filter(r -> r.getOwnerId() == owner && r.getApiKeyCiphertext() != null && allowed.contains(r.getBaseUrl()))
                .collect(Collectors.toMap(ModelRevisionEntity::getId, ModelRevisionEntity::getConnectorId));
        for (var m : modelMap.values()) {
            var status = modelStatus(m, ready, m.getRevisionId());
            results.add(new CapabilityCandidate("model:" + m.getId() + "@" + m.getRevisionId(), "MODEL",
                    m.getName(), "文本模型推理", TEXT.deepCopy(), TEXT.deepCopy(), status, List.of("model.invoke"), null, null, null, null));
        }
        for (var binding : visible) {
            var version = published.get(binding.getAgentVersionId());
            var definition = metadata.get(binding.getAgentId());
            if (version == null || !version.getAgentId().equals(definition.getId())) continue;
            var purpose = Objects.toString(definition.getDescription(), "").strip();
            var status = binding.isEnabled() ? modelStatus(modelMap.get(version.getModelConnectorId()),
                    ready, version.getModelRevisionId()) : "DISABLED";
            results.add(new CapabilityCandidate("agent-connector:" + binding.getId() + "@1", "AGENT",
                    binding.getName(), purpose.isEmpty() ? "内置智能体文本对话" : purpose,
                    TEXT.deepCopy(), TEXT.deepCopy(), status, List.of("agent.run", "model.invoke"), null, null, null, null));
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
                .collect(Collectors.groupingBy(DeviceCapabilityEntity::getDeviceId, Collectors.mapping(
                        DeviceCapabilityEntity::getScope, Collectors.toSet())));
        var local = bindings.stream().filter(b -> b.getDeviceConnectorId() != null)
                .collect(Collectors.groupingBy(AgentConnectorEntity::getDeviceConnectorId));
        for (var device : devices.findByOwnerIdOrderById(owner)) {
            var instance = instances.get(device.getId());
            if (instance == null || device.isRevoked()) continue;
            var id = device.getId().toString();
            var revision = instance.getVersion().toString();
            var scopes = declared.getOrDefault(device.getId(), Set.of());
            var state = !instance.isEnabled() ? "DISABLED" : access.online(device) ? "AVAILABLE" : "OFFLINE";
            for (var scope : scopes) {
                if (scope.startsWith("acp.")) continue;
                var op = DeviceTools.OPERATIONS.get(scope);
                results.add(new CapabilityCandidate("device:" + id + ":" + scope, "DEVICE", scope,
                        op == null ? "设备自定义操作" : op.description(), op == null ? OBJECT.deepCopy() : JSON.readTree(op.schema()),
                        OBJECT.deepCopy(), state, List.of("device.invoke", scope), id, device.getName(), revision, scope));
            }
            // ACP 仅通过显式绑定发现，撤下工具后保留诊断状态，不能降级成普通设备操作。
            for (var binding : local.getOrDefault(device.getId(), List.of())) {
                var scope = "acp." + binding.getToolId() + "@1";
                var status = !binding.isEnabled() ? "DISABLED" :
                        !AcpGateway.supports(scope) || !scopes.contains(scope) ? "TOOL_MISSING" : state;
                results.add(new CapabilityCandidate("agent-connector:" + binding.getId() + "@1", "LOCAL_ACP",
                        binding.getName(), "本地 ACP 文本对话，仅支持文本轮次", TEXT.deepCopy(), TEXT.deepCopy(), status,
                        List.of("agent.run", "device.invoke", scope), id, device.getName(), revision, binding.getToolId()));
            }
        }
    }
}
