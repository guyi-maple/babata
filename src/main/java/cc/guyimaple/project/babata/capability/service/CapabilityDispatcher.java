package cc.guyimaple.project.babata.capability.service;

import cc.guyimaple.project.babata.capability.web.response.CatalogTool;
import cc.guyimaple.project.babata.capability.web.response.InvocationResult;
import cc.guyimaple.project.babata.capability.domain.dto.PlanCall;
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

    /** 一次锁定扩展授权，按实际调用记录回执。 */
    BiFunction<String, String, Map<String, Object>> extension(
            long owner, long grantId, long definition, int revision, long runId,String scope,boolean async);

    /** 校验账户和幂等键后调用内置工具。 */
    InvocationResult invoke(Long capabilityId, String key, JsonNode input);
}
