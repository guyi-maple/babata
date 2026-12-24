package cc.guyimaple.project.babata.service.impl.capability.resource;

import cc.guyimaple.project.babata.exception.api.InvalidField;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import tools.jackson.databind.JsonNode;
import java.util.*;

/** 仅使用本地 2020-12 元模式，限制声明式映射与入口字段。 */
final class ResourceValidation {
    private static final SchemaRegistry REGISTRY = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
    private static final String DIALECT = "https://json-schema.org/draft/2020-12/schema";

    private ResourceValidation() {}

    static void check(boolean valid, String path) {
        if (!valid) throw new InvalidField(path);
    }

    static void fields(JsonNode body, String... allowed) {
        check(body.isObject() && !body.isEmpty(), "$");
        var names = Set.of(allowed);
        for (var key : body.propertyNames()) check(names.contains(key), key);
    }

    static String text(JsonNode body, String field) {
        var node = body.path(field);
        check(node.isString() && !node.asString().isBlank() && node.asString().equals(node.asString().strip())
                && node.asString().length() <= 1024, field);
        return node.asString();
    }

    static String key(JsonNode body, String field) {
        String value = text(body, field);
        check(value.matches("[a-zA-Z0-9_-]+(\\.[a-zA-Z0-9_-]+)+") && value.length() <= 128, field);
        return value;
    }

    static JsonNode object(JsonNode body, String field) {
        check(body.path(field).isObject(), field);
        return body.get(field);
    }

    static boolean enabled(JsonNode body) {
        check(!body.has("enabled") || body.get("enabled").isBoolean(), "enabled");
        return body.path("enabled").asBoolean(true);
    }

    static JsonNode schema(JsonNode body, String field) {
        var schema = object(body, field);
        // 在编译用户契约前拒绝引用和方言切换，避免加载外部文档。
        local(schema, field);
        try {
            var errors = REGISTRY.getSchema(SchemaLocation.of(DIALECT)).validate(schema);
            if (!errors.isEmpty()) throw new InvalidField(field + errors.getFirst().getInstanceLocation());
            REGISTRY.getSchema(schema);
        } catch (InvalidField e) {
            throw e;
        } catch (RuntimeException e) {
            throw new InvalidField(field);
        }
        return schema;
    }

    private static void local(JsonNode node, String path) {
        if (node.isObject()) {
            for (var entry : node.properties()) {
                String name = entry.getKey();
                check(!Set.of("$ref","$dynamicRef","$recursiveRef","$id").contains(name)
                        && (!name.equals("$schema") || DIALECT.equals(entry.getValue().asString(""))), path);
                local(entry.getValue(), path + "/" + name);
            }
        } else if (node.isArray()) {
            for (var child : node) local(child, path);
        }
    }

    static void configuration(JsonNode schema, JsonNode config) {
        var errors = REGISTRY.getSchema(schema).validate(config);
        if (!errors.isEmpty()) throw new InvalidField("config" + errors.getFirst().getInstanceLocation());
    }

    static JsonNode mapping(JsonNode body, JsonNode input) {
        var mapping = object(body, "mapping");
        if (mapping.isEmpty()) return mapping;
        fields(mapping, "rename", "constants");
        // 先保留未改名的输入字段，避免多个来源覆盖同一个目标。
        var targets = new HashSet<>(input.path("properties").propertyNames());
        if (mapping.has("rename")) {
            var rename = object(mapping, "rename");
            check(targets.containsAll(rename.propertyNames()), "mapping.rename");
            targets.removeAll(rename.propertyNames());
            for (var source : rename.propertyNames()) target(targets, text(rename, source));
        }
        if (mapping.has("constants")) {
            for (var entry : object(mapping, "constants").properties()) {
                target(targets, entry.getKey());
                check(!entry.getValue().isContainer(), "mapping.constants");
            }
        }
        return mapping;
    }

    private static void target(Set<String> targets, String name) {
        check(name.matches("[a-zA-Z_][a-zA-Z0-9_-]*") && targets.add(name)
                && !Set.of("endpoint","url","headers","authorization","credentialref","host","method","path")
                .contains(name.toLowerCase(Locale.ROOT)), "mapping");
    }
}
