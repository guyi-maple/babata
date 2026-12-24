package cc.guyimaple.project.babata.capability.domain.dto;

import cc.guyimaple.project.babata.capability.provider.CapabilityBinding;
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

    /** 保持已有内置只读适配器的构造方式。 */
    public CapabilityDescriptor(String code, int version, String description, JsonNode inputSchema, JsonNode outputSchema) {
        this(code, version, description, inputSchema, outputSchema, CapabilityPolicy.builtin(code));
    }

    /** 使用声明版本组成可解析引用。 */
    public String ref() { return code + "@" + version; }
    /** 支持不同来源和资源注册同名同版本能力。引用不包含原始资源地址。 */
    public String providerRef() {
        return "provider:" + CapabilityBinding.digest(policy.provider(),policy.resource()) + ":" + ref();
    }

}
