package cc.guyimaple.project.babata.capability;

import java.util.List;
import tools.jackson.databind.JsonNode;

/** 只读候选描述；状态表示连接可用性，权限列表只描述调用要求，不授予权限。 */
public record CapabilityCandidate(String ref, String kind, String name, String description,
                                  JsonNode inputSchema, JsonNode outputSchema, String status,
                                  List<String> requiredPermissions, String deviceId, String deviceName,
                                  String deviceVersion, String toolId,
                                  CapabilityPolicy policy, String binding, String publication) {
    /** 返回应用当前账户发布状态的副本。 */
    public CapabilityCandidate published(String value) {
        return new CapabilityCandidate(ref, kind, name, description, inputSchema, outputSchema, status,
                requiredPermissions, deviceId, deviceName, deviceVersion, toolId, policy, binding, value);
    }
}
