package cc.guyimaple.project.babata.capability.service;

import cc.guyimaple.project.babata.capability.CatalogTool;
import cc.guyimaple.project.babata.capability.InvocationResult;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/** 约定可用能力查询、编排注册和调用操作。 */
public interface CapabilityDispatcher {

    /** 列出默认内置工具。 */
    List<CatalogTool> catalog();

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

    /** 校验账户和幂等键后调用内置工具。 */
    InvocationResult invoke(Long capabilityId, String key, JsonNode input);
}
