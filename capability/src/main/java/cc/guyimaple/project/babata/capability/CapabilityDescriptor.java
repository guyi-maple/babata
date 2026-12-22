package cc.guyimaple.project.babata.capability;

import tools.jackson.databind.JsonNode;

/** 描述能力代码、版本及输入输出的 JSON 模式。 */
public record CapabilityDescriptor(String code, int version, String description,
                                   JsonNode inputSchema, JsonNode outputSchema) {}
