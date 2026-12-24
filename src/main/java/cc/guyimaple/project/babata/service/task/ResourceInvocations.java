package cc.guyimaple.project.babata.service.task;

import tools.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

/** HTTP 和会话工具共同使用的资源网关入口。 */
public interface ResourceInvocations extends cc.guyimaple.project.babata.service.capability.resource.ResourcePublication {
    /** 仅列出当前账户在指定资源上仍有额度的已发布操作。 */
    List<Map<String, Object>> available(long resourceId);

    /** 幂等登记精确目标，只读操作按发布授权执行，其他操作等待确认。 */
    Map<String, Object> submit(JsonNode request);

    /** 按调用编号查询本人已有回执，不补发业务请求。 */
    Map<String, Object> get(String invocationId);

    /** 仅处理受信会话宿主转发的搜索和冻结调用，不接受审批指令。 */
    JsonNode tool(JsonNode request);
}
