package cc.guyimaple.project.babata.capability.service;

import cc.guyimaple.project.babata.capability.web.response.CatalogTool;
import cc.guyimaple.project.babata.capability.web.response.InvocationResult;
import cc.guyimaple.project.babata.capability.domain.dto.PlanCall;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;

/** 约定可用能力查询、编排注册和调用操作。 */
public interface CapabilityDispatcher {

    /** 列出默认内置工具。 */
    List<CatalogTool> catalog();

    /** 为当前账户的已发布团队版本登记只读调用授权。 */
    long registerTeam(long definition, int revision);

    /** 在启动运行的事务内检查团队授权并记录已接受的运行。 */
    void acceptPlans(long runId, List<PlanCall> calls);

    /** 校验账户和幂等键后调用内置工具。 */
    InvocationResult invoke(Long capabilityId, String key, JsonNode input);
}
