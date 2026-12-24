package cc.guyimaple.project.babata.orchestration.planner;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cc.guyimaple.project.babata.orchestration.planner.PlanCompiler.object;

/** 校验 FlowGram 的自由布局和固定布局快照，保留插件定义的表单及元数据。 */
public final class FlowGramDocument {
    private FlowGramDocument() {}

    /** 冻结前检查节点身份及连线，草稿允许保留未完成的编辑。 */
    public static void validate(Map<String, Object> body) {
        check(Set.of("schemaVersion", "layout", "document", "editor", "execution", "policy", "entry").containsAll(body.keySet()));
        boolean free = "free".equals(body.get("layout"));
        check(free || "fixed".equals(body.get("layout")));
        if (body.containsKey("execution")) {
            check(!free);
            var execution = object(body.get("execution"));
            check(!list(execution.get("nodes")).isEmpty());
            visit(execution.get("nodes"), execution.get("edges"), true, 0);
        }
        var document = object(body.get("document"));
        check(!list(document.get("nodes")).isEmpty());
        visit(document.get("nodes"), free ? document.get("edges") : List.of(), free, 0);
    }

    /** 将声明式画布连线转换为同一受限 DSL，原生插件文档不取得网关权限。 */
    public static Map<String,Object> plan(Map<String,Object> body) {
        if (!Integer.valueOf(2).equals(body.get("schemaVersion"))) return body;
        var graph = body.get("free".equals(body.get("layout")) ? "document" : "execution");
        if (graph==null) return body;
        var raw = list(object(graph).get("nodes"));
        if (!body.containsKey("entry") && raw.stream().noneMatch(n -> Set.of("CALL","TOOL","AGENT")
                .contains(object(n).getOrDefault("type","")))) return body;
        var nodes = new java.util.ArrayList<Map<String,Object>>();
        for (var item : raw) {
            var node = object(item);
            var data = new java.util.HashMap<>(object(node.getOrDefault("data",Map.of())));
            data.put("id",id(node.get("id")));
            data.put("type",id(node.get("type")));
            nodes.add(data);
        }
        var edges = new java.util.ArrayList<Map<String,Object>>();
        for (var item : list(object(graph).get("edges"))) {
            var edge = object(item);
            var link = new java.util.HashMap<String,Object>();
            link.put("from",id(edge.get("sourceNodeID")));
            link.put("to",id(edge.get("targetNodeID")));
            if (edge.containsKey("when")) link.put("when",edge.get("when"));
            edges.add(link);
        }
        return Map.of("schemaVersion",1,"entry",id(body.get("entry")),"policy",object(body.get("policy")),
                "nodes",nodes,"edges",edges);
    }

    private static void visit(Object nodes, Object edges, boolean free, int depth) {
        check(depth <= 64);
        // 每个子画布独立解析端点，禁止跨画布误连。
        var ids = new HashSet<String>();
        for (var raw : list(nodes)) {
            var node = object(raw);
            check(ids.add(id(node.get("id"))));
            var type = node.get("type");
            check(!free && type == null || type instanceof String s && !s.isBlank() || type instanceof Number);
            if (node.containsKey("blocks") || node.containsKey("edges")) {
                visit(node.getOrDefault("blocks", List.of()), node.getOrDefault("edges", List.of()), free, depth + 1);
            }
        }
        for (var raw : list(edges)) {
            var edge = object(raw);
            check(ids.contains(id(edge.get("sourceNodeID"))) && ids.contains(id(edge.get("targetNodeID"))));
            for (var key : List.of("sourcePortID", "targetPortID")) {
                var port = edge.get(key);
                check(port == null || port instanceof Number || port instanceof String);
            }
        }
    }

    private static String id(Object value) {
        check(value instanceof String s && !s.isBlank());
        return (String) value;
    }

    private static List<?> list(Object value) {
        check(value instanceof List<?>);
        return (List<?>) value;
    }

    private static void check(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Invalid FlowGram document");
    }
}
