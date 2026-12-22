package cc.guyimaple.project.babata.capability;

import tools.jackson.databind.JsonNode;

/** 定义本地能力的元数据和执行契约。 */
public interface CapabilityProvider {
    /** 提供能力版本及用于校验的输入输出模式。 */
    CapabilityDescriptor descriptor();
    /** 处理已通过模式校验的输入并返回结构化结果。 */
    JsonNode invoke(JsonNode input);
}
