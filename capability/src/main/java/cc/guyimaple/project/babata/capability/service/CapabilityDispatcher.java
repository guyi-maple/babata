package cc.guyimaple.project.babata.capability.service;

import cc.guyimaple.project.babata.capability.GrantedCapability;
import cc.guyimaple.project.babata.capability.InvocationResult;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/** 约定可用能力查询、显式开通和授权执行操作。 */
public interface CapabilityDispatcher {

    /** 筛选有效且仍有额度的授权。 */
    List<GrantedCapability> catalog();

    /** 后台按已锁定任务的账户校验能力，不依赖 HTTP 身份。 */
    List<GrantedCapability> catalogFor(long owner);

    /** 开通仅可经审批网关使用的模拟写权限。 */
    GrantedCapability enableMockWrite();

    /** 为本地模拟天气创建或复用只读权限。 */
    GrantedCapability enableMockWeather();

    /** 为当前账户的已验证编排开通仅该版本可用的本地只读能力。 */
    long registerPlan(long definition, int revision, boolean team);

    /** 在启动运行的事务内扣减团队额度并记录已接受的运行。 */
    void acceptTeam(long grantId, long definition, int revision, long runId);

    /** 在推进事务中一次锁定模拟转写授权，返回按逻辑节点记账的执行函数。 */
    BiFunction<String, String, Map<String, Object>> transcriber(
            long owner, long grantId, long definition, int revision, long runId);

    /** 检查授权与幂等键后执行能力并记录结果。 */
    InvocationResult invoke(Long capabilityId, Long grantId, String key, JsonNode input);
}
