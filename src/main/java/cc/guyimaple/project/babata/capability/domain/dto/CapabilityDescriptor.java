package cc.guyimaple.project.babata.capability.domain.dto;

import tools.jackson.databind.JsonNode;

/** 描述能力代码、版本及输入输出的 JSON 模式。 */
public record CapabilityDescriptor(String code, int version, String description,
                                   JsonNode inputSchema, JsonNode outputSchema, CapabilityPolicy policy) {
    /** 校验代码、修订和模式边界。 */
    public CapabilityDescriptor {
        if (code == null || !code.matches("[a-z][a-z0-9_.-]{0,63}") || version < 1
                || description == null || description.isBlank() || policy == null
                || inputSchema == null || outputSchema == null || !inputSchema.isObject()
                || !outputSchema.isObject()) throw new IllegalArgumentException();
    }

    /** 使用内置工具的默认只读策略。 */
    public CapabilityDescriptor(String code, int version, String description, JsonNode inputSchema, JsonNode outputSchema) {
        this(code, version, description, inputSchema, outputSchema, CapabilityPolicy.builtin(code));
    }

    /** 使用声明版本组成可解析引用。 */
    public String ref() { return code + "@" + version; }
}
