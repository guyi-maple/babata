package cc.guyimaple.project.babata.capability.service;

import cc.guyimaple.project.babata.capability.web.response.CatalogTool;
import cc.guyimaple.project.babata.capability.web.response.InvocationResult;
import tools.jackson.databind.JsonNode;

import java.util.List;

/** 约定可用能力查询和调用操作。 */
public interface CapabilityDispatcher {

    /** 列出默认内置工具。 */
    List<CatalogTool> catalog();

    /** 校验账户和幂等键后调用内置工具。 */
    InvocationResult invoke(Long capabilityId, String key, JsonNode input);
}
