package cc.guyimaple.project.babata.capability.provider;

import cc.guyimaple.project.babata.capability.domain.dto.CapabilityDescriptor;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 统一工作台与命令行的内置工具清单和参数校验。 */
public final class BuiltinTool implements CapabilityProvider {
    private static final Map<String, BuiltinTool> TOOLS = List.of(
            new BuiltinTool(new CurrentTimeProvider(Clock.systemUTC())), new BuiltinTool(new WebSearchProvider()))
            .stream().collect(Collectors.toUnmodifiableMap(tool -> tool.descriptor().code(), Function.identity()));
    private final CapabilityProvider provider;
    private final Schema input;
    private final Schema output;

    private BuiltinTool(CapabilityProvider provider) {
        this.provider = provider;
        var registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
        input = registry.getSchema(descriptor().inputSchema());
        output = registry.getSchema(descriptor().outputSchema());
    }

    /** 返回仅包含免授权只读工具的不可变目录。 */
    public static Map<String, BuiltinTool> catalog() {
        return TOOLS;
    }

    /** 仅信任内置目录中的完整版本引用，扩展即使同名也不能获得默认权限。 */
    public static boolean isDefault(String ref) {
        return TOOLS.values().stream().anyMatch(tool -> tool.descriptor().ref().equals(ref));
    }

    /** 提供工具名称和模型可见的参数说明。 */
    @Override
    public CapabilityDescriptor descriptor() {
        return provider.descriptor();
    }

    /** 在访问外部服务前校验输入，在交给模型前验证输出。 */
    @Override
    public JsonNode invoke(JsonNode arguments) {
        if (arguments == null || !input.validate(arguments).isEmpty()) throw new IllegalArgumentException("Invalid input");
        var result = provider.invoke(arguments);
        if (!output.validate(result).isEmpty()) throw new IllegalStateException("Invalid provider response");
        return result;
    }
}
