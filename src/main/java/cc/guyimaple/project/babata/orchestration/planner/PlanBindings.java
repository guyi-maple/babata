package cc.guyimaple.project.babata.orchestration.planner;

import cc.guyimaple.project.babata.capability.domain.dto.CapabilityCandidate;
import cc.guyimaple.project.babata.task.domain.entity.TaskStepEntity;
import cc.guyimaple.project.babata.capability.provider.CapabilityBinding;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;
import java.util.regex.Pattern;
import static cc.guyimaple.project.babata.orchestration.planner.PlanCompiler.object;

/** 在发布、增量编译和投递边界使用同一份参数与回执契约。 */
public final class PlanBindings {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final SchemaRegistry SCHEMAS = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
    private static final Pattern PATH = Pattern.compile(
            "\\$\\{(?:input\\.([a-zA-Z][a-zA-Z0-9_]*)|steps\\.([a-zA-Z][a-zA-Z0-9_-]*)\\.output(?:\\.([a-zA-Z_][a-zA-Z0-9_-]*))?)\\}");
    private PlanBindings() {}

    private static void check(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Invalid capability mapping");
    }

    /** 用实际数据验证完整 JSON Schema。 */
    public static void validate(CapabilityCandidate c, JsonNode value, String direction) {
        var schema = "INPUT".equals(direction) ? c.inputSchema() : c.outputSchema();
        if (value == null || !SCHEMAS.getSchema(schema).validate(value).isEmpty()) throw new IllegalArgumentException();
    }

    static String source(Object value) {
        if (!(value instanceof String s) || !s.contains("${")) return null;
        var match = PATH.matcher(s);
        check(match.matches());
        return match.group(2);
    }

    /** 取得计划在启动时需要的输入名称。 */
    public static Set<String> fields(List<Map<String,Object>> nodes) {
        var fields = new HashSet<String>();
        for (var node : nodes) {
            if (node.get("path") instanceof String p && p.startsWith("input.")) fields.add(p.substring(6));
            for (var value : object(node.getOrDefault("mapping",Map.of())).values()) {
                if (value instanceof String s && s.startsWith("${input.")) {
                    source(s);
                    fields.add(s.substring(8,s.length()-1));
                }
            }
        }
        return fields;
    }

    private static CapabilityCandidate candidate(Map<String,Object> node) {
        return JSON.convertValue(node.get("contract"),CapabilityCandidate.class);
    }

    /** 对拓扑有序的映射做静态检查，动态值在具体化后复核。 */
    public static void verify(List<Map<String,Object>> nodes, Map<String,Object> input) {
        var prior = new HashMap<String,Map<String,Object>>();
        for (var node : nodes) {
            if (node.containsKey("mapping")) verifyCall(node,prior,input);
            if (node.get("path") instanceof String path && path.startsWith("steps.")) {
                var parts = path.split("\\.");
                var producer = prior.get(parts[1]);
                if (producer!=null && producer.containsKey("contract")) {
                    var schema = candidate(producer).outputSchema();
                    if (parts.length==4) schema = schema.path("properties").path(parts[3]);
                    check("string".equals(schema.path("type").asString("")));
                }
            }
            prior.put((String)node.get("id"),node);
        }
    }

    private static void verifyCall(Map<String,Object> node, Map<String,Map<String,Object>> prior,Map<String,Object> input) {
        var c = candidate(node);
        var mapping = object(node.get("mapping"));
        var schema = c.inputSchema();
        check("object".equals(schema.path("type").asString("")));
        for (var key : schema.path("required")) check(mapping.containsKey(key.asString()));
        boolean complete = true;
        var resolved = new HashMap<>(mapping);
        for (var entry : mapping.entrySet()) {
            var key = entry.getKey();
            var expected = schema.path("properties").path(key);
            check(!expected.isMissingNode() || schema.path("additionalProperties").asBoolean(true));
            var value = entry.getValue();
            var from = source(value);
            if (from!=null) {
                complete = false;
                var producer = prior.get(from);
                check(producer!=null);
                var match = PATH.matcher((String)value);
                check(match.matches());
                var name = match.group(3);
                if (producer.containsKey("contract")) {
                    var other = candidate(producer);
                    var actual = other.outputSchema();
                    if (name!=null) actual = actual.path("properties").path(name);
                    check(!actual.isMissingNode());
                    compatible(actual,expected);
                } else {
                    check(name==null || name.equals("text"));
                    compatible(JSON.valueToTree(Map.of("type","string")),expected);
                }
                continue;
            }
            if (value instanceof String s && s.startsWith("${input.")) {
                if (input==null) {
                    complete = false;
                    continue;
                }
                check(input.containsKey(s.substring(8,s.length()-1)));
                value = input.get(s.substring(8,s.length()-1));
                resolved.put(key,value);
            }
            if (!expected.isMissingNode() && !expected.has("$ref"))
                check(SCHEMAS.getSchema(expected).validate(JSON.valueToTree(value)).isEmpty());
        }
        if (complete) validate(c,JSON.valueToTree(resolved),"INPUT");
    }

    private static void compatible(JsonNode actual,JsonNode expected) {
        if (expected.has("type") && actual.has("type")) {
            check(actual.get("type").equals(expected.get("type"))
                    || "integer".equals(actual.path("type").asString("")) && "number".equals(expected.path("type").asString("")));
        }
        if (expected.has("items") && actual.has("items")) compatible(actual.get("items"),expected.get("items"));
        if (expected.has("maxItems") && actual.has("minItems")) check(actual.get("minItems").asInt()<=expected.get("maxItems").asInt());
        if (expected.has("minItems") && actual.has("maxItems")) check(actual.get("maxItems").asInt()>=expected.get("minItems").asInt());
    }

    /** 从已完成步骤中读取结构化值。操作摘要不包含模型可改写的节点名和轮次。 */
    public static Map<String,Object> materialize(Map<String,Object> node, Map<String,Object> input,
                                                  Map<String,TaskStepEntity> rows) {
        var c = candidate(node);
        var args = JSON.createObjectNode();
        object(node.get("mapping")).forEach((key,value) -> {
            var match = PATH.matcher(value instanceof String s ? s : "");
            if (!match.matches()) args.set(key,JSON.valueToTree(value));
            else if (match.group(1)!=null) args.set(key,JSON.valueToTree(input.get(match.group(1))));
            else {
                var row = rows.get(match.group(2));
                var text = (String)row.getOutput().get("text");
                var data = "capability".equals(row.getInput().get("kind")) ? JSON.readTree(text) : JSON.valueToTree(text);
                if (match.group(3)!=null && "capability".equals(row.getInput().get("kind"))) data = data.path(match.group(3));
                check(!data.isMissingNode());
                args.set(key,data);
            }
        });
        validate(c,args,"INPUT");
        return Map.of("kind","capability","ref",c.ref(),"text",args.toString(),"policy",
                Map.of("binding",c.binding(),"publication",node.get("publication"),"input",args.toString(),
                       "effect",c.policy().effect(),"operation",CapabilityBinding.digest(c.ref(),args),
                       "requiresApproval",c.requiresApproval()));
    }
}
