package cc.guyimaple.project.babata.service.capability.resource;

import tools.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

/** 提供账户内的契约发布、资源管理和离线校验。 */
public interface ResourceService {

    /** 校验并发布不可变的资源类型版本。 */
    Map<String, Object> defineType(JsonNode body);

    /** 按类型键和版本分页读取资源定义。 */
    List<Map<String, Object>> types(Map<String, String> params, int limit, int offset);

    /** 校验输入输出契约并发布能力版本。 */
    Map<String, Object> defineCapability(JsonNode body);

    /** 按能力键和版本分页读取能力定义。 */
    List<Map<String, Object>> capabilities(Map<String, String> params, int limit, int offset);

    /** 绑定指定定义并创建资源草稿。 */
    Map<String, Object> create(JsonNode body);

    /** 按类型、状态、标签和能力筛选账户资源。 */
    List<Map<String, Object>> list(Map<String, String> params, int limit, int offset);

    /** 读取资源详情和配置的绑定。 */
    Map<String, Object> detail(long id);

    /** 核对修订并更新配置或生命周期。 */
    Map<String, Object> update(long id, String expected, JsonNode body);

    /** 按预期修订归档并保留原始绑定。 */
    Map<String, Object> archive(long id, String expected);

    /** 核对资源修订后替换访问入口。 */
    Map<String, Object> access(long id, String expected, JsonNode body);

    /** 为资源新增或更新指定版本的操作绑定。 */
    Map<String, Object> bind(long id, long capabilityId, String expected, JsonNode body);

    /** 按预期修订移除操作并复核启用条件。 */
    Map<String, Object> unbind(long id, long capabilityId, String expected);
}
