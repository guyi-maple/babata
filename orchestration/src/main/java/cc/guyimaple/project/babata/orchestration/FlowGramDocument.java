package cc.guyimaple.project.babata.orchestration;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cc.guyimaple.project.babata.orchestration.PlanCompiler.object;

/** 校验 FlowGram 的自由布局和固定布局快照，保留插件定义的表单及元数据。 */
public final class FlowGramDocument {
    private FlowGramDocument() {}

    /** 冻结前检查节点身份及连线，草稿允许保留未完成的编辑。 */
    public static void validate(Map<String, Object> body) {
        check(Set.of("schemaVersion", "layout", "document", "editor", "execution").containsAll(body.keySet()));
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
