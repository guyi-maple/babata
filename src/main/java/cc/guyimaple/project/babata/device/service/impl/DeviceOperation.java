package cc.guyimaple.project.babata.device.service.impl;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import tools.jackson.databind.json.JsonMapper;

import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import tools.jackson.databind.JsonNode;
import java.util.Set;

/** 平台内置工具和设备声明共用参数与回执校验。只允许无外部引用的扁平契约。 */
record DeviceOperation(String description, JsonNode input, JsonNode output, boolean readOnly) {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final SchemaRegistry SCHEMAS = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);

    DeviceOperation(String description, List<String> fields) {
        this(description, JSON.valueToTree(Map.of("type", "object", "required", fields, "additionalProperties", false,
                "properties", fields.stream().collect(Collectors.toMap(f -> f,
                        f -> Map.of("type", "string", "maxLength", 2048))))), JSON.valueToTree(Map.of("type", "object")), false);
    }

    static String validate(Object declaration) {
        JsonNode body = JSON.valueToTree(declaration);
        if (!body.propertyNames().equals(Set.of("description", "effect", "inputSchema", "outputSchema"))
                || !body.path("description").isString() || body.get("description").asString().isBlank()
                || body.get("description").asString().length() > 512
                || !Set.of("READ_ONLY", "SIDE_EFFECT").contains(body.path("effect").asString("")))
            throw new IllegalArgumentException();
        for (var key : List.of("inputSchema", "outputSchema")) {
            var schema = body.path(key);
            if (!schema.propertyNames().equals(Set.of("type", "properties", "required", "additionalProperties"))
                    || !"object".equals(schema.path("type").asString("")) || !schema.path("properties").isObject()
                    || !schema.path("required").isArray() || !schema.path("additionalProperties").isBoolean()
                    || schema.get("additionalProperties").asBoolean()) throw new IllegalArgumentException();
            var properties = schema.get("properties");
            for (var required : schema.get("required"))
                if (!required.isString() || !properties.has(required.asString())) throw new IllegalArgumentException();
            for (var field : properties.properties()) {
                var value = field.getValue();
                if (!field.getKey().matches("[a-zA-Z][a-zA-Z0-9_]{0,63}") || !value.isObject()
                        || !Set.of("type", "enum").containsAll(value.propertyNames())
                        || (key.equals("inputSchema") || value.has("type")) && !Set.of("string", "integer", "number", "boolean")
                                .contains(value.path("type").asString("")))
                    throw new IllegalArgumentException();
                if (value.has("enum") && (!value.get("enum").isArray() || value.get("enum").isEmpty()
                        || value.get("enum").values().stream().anyMatch(v -> !v.isString()))) throw new IllegalArgumentException();
            }
        }
        return body.toString();
    }

    static DeviceOperation declared(String contract) {
        var body = JSON.readTree(contract);
        return new DeviceOperation(body.get("description").asString(), body.get("inputSchema"), body.get("outputSchema"),
                "READ_ONLY".equals(body.get("effect").asString()));
    }

    void check(JsonNode value, boolean result) {
        if (!SCHEMAS.getSchema(result ? output : input).validate(value).isEmpty()) throw new IllegalArgumentException();
    }
}
