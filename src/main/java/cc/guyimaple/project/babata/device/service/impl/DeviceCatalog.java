package cc.guyimaple.project.babata.device.service.impl;

import cc.guyimaple.project.babata.capability.domain.dto.CapabilityCandidate;
import cc.guyimaple.project.babata.capability.domain.dto.CapabilityPolicy;
import cc.guyimaple.project.babata.agent.domain.entity.AgentConnectorEntity;
import cc.guyimaple.project.babata.device.domain.entity.DeviceCapabilityEntity;
import cc.guyimaple.project.babata.device.domain.repository.DeviceCapabilityRepository;
import cc.guyimaple.project.babata.device.domain.repository.DeviceRepository;
import static cc.guyimaple.project.babata.capability.provider.CapabilityBinding.candidate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.*;
import java.util.stream.Collectors;

/** 将账户设备声明转换为目录候选，设备协议细节留在设备模块。 */
@Service
@RequiredArgsConstructor
public class DeviceCatalog {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonNode MESSAGE = JSON.readTree("""
            {"type":"string","minLength":1,"maxLength":32000,"pattern":"\\\\S"}
            """);
    private static final JsonNode TEXT = JSON.readTree("{\"type\":\"string\"}");
    private static final JsonNode OBJECT = JSON.readTree("{\"type\":\"object\"}");
    private final DeviceRepository devices;
    private final DeviceCapabilityRepository capabilities;
    private final DeviceAccess access;

    /** 在同一账户快照中追加普通操作与显式绑定的本机 ACP，保留离线状态供诊断。 */
    public void append(long owner, List<AgentConnectorEntity> bindings, List<CapabilityCandidate> results) {
        var instances = access.instances(owner);
        if (instances.isEmpty()) return;
        var declared = capabilities.findByOwnerId(owner).stream().filter(DeviceCapabilityEntity::isDeclared)
                .collect(Collectors.groupingBy(DeviceCapabilityEntity::getDeviceId,
                        Collectors.toMap(DeviceCapabilityEntity::getScope, java.util.function.Function.identity())));
        var local = bindings.stream().filter(b -> b.getDeviceConnectorId() != null)
                .collect(Collectors.groupingBy(AgentConnectorEntity::getDeviceConnectorId));
        for (var device : devices.findByOwnerIdOrderById(owner)) {
            var instance = instances.get(device.getId());
            if (instance == null || device.isRevoked()) continue;
            var id = device.getId().toString();
            var revision = instance.getVersion().toString();
            var entries = declared.getOrDefault(device.getId(), Map.of());
            var scopes = entries.keySet();
            var state = !instance.isEnabled() ? "DISABLED" : access.online(device) ? "AVAILABLE" : "OFFLINE";
            for (var scope : scopes) {
                if (scope.startsWith("acp.")) continue;
                var row = entries.get(scope);
                var op = DeviceTools.operation(row);
                boolean read = op != null && op.readOnly();
                var ref = "device:" + id + ":" + scope;
                results.add(candidate(owner,ref,"DEVICE",scope,op == null ? "设备自定义操作" : op.description(),
                        op == null ? OBJECT : op.input(), op == null ? OBJECT : op.output(),state,id,device.getName(),revision,scope,
                        new CapabilityPolicy("device",ref,List.of(),read ? "READ_ONLY" : "SIDE_EFFECT",
                                read ? "MEDIUM" : "HIGH",List.of("device.invoke",scope),
                                "SYNC",30,false,false,false,"MANUAL"),device.getSessionId(),row.getGeneration()));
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
                        device.getSessionId(),scopes.contains(scope) ? entries.get(scope).getGeneration() : null,binding.getUpdateAt()));
            }
        }
    }
}
