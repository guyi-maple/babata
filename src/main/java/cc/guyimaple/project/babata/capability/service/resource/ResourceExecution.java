package cc.guyimaple.project.babata.capability.service.resource;

import tools.jackson.databind.JsonNode;
import java.util.Map;

/** 提供管理探测及仅供受信任网关使用的同步执行契约。 */
public interface ResourceExecution {
    /** 在当前服务端检查已启用入口，只返回健康状态与发现候选。 */
    Map<String, Object> probe(long resourceId);

    /** 根据网关冻结的账户、资源修订与操作执行只读调用，拒绝过期目标。 */
    JsonNode invoke(long ownerId, long resourceId, long revision, long capabilityId, JsonNode input);

    /** 在网关完成审批和额度预留后执行，每次发送前重查授权。 */
    JsonNode dispatch(long ownerId, long resourceId, long revision, long capabilityId, JsonNode input,
                      java.util.function.BooleanSupplier authorized);
}
