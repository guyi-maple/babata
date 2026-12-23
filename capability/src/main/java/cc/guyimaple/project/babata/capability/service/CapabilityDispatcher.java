package cc.guyimaple.project.babata.capability.service;

import cc.guyimaple.project.babata.capability.GrantedCapability;
import cc.guyimaple.project.babata.capability.InvocationResult;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/** 约定可用能力查询、显式开通和授权执行操作。 */
public interface CapabilityDispatcher {

    /** 列出默认内置工具和仍有额度的授权能力。 */
    List<GrantedCapability> catalog();

    /** 后台按已锁定任务的账户校验能力，不依赖 HTTP 身份。 */
    List<GrantedCapability> catalogFor(long owner);

    /** 开通仅可经审批网关使用的模拟写权限。 */
    GrantedCapability enableMockWrite();

    /** 为当前账户的已验证编排开通仅该版本可用的本地只读能力。 */
    long registerPlan(long definition, int revision, String scope);

    /** 在启动运行的事务内扣减团队额度并记录已接受的运行。 */
    void acceptPlans(long runId, List<PlanCall> calls);

    /** 锁定该版本的创作授权，供就绪节点逐个扣减并记录实际模板。 */
    java.util.function.BiPredicate<String,String> renderer(long owner, long grantId, long definition,
                                                          int revision, long runId);

    /** 在推进事务中一次锁定模拟转写授权，返回按逻辑节点记账的执行函数。 */
    BiFunction<String, String, Map<String, Object>> transcriber(
            long owner, long grantId, long definition, int revision, long runId);

    /** 校验账户和幂等键后调用内置工具，显式授权不能用于此入口。 */
    InvocationResult invoke(Long capabilityId, Long grantId, String key, JsonNode input);

    /** 为已审批的单次纪要写入预留业务键，禁止重发。 */
    void reserveMinutes(long owner, long grant, long meeting, String target, String businessKey);

    /** 将发布或人工核对结果关联到已预留的调用。 */
    void settleMinutes(long owner, String businessKey, String status, String documentId);
}
