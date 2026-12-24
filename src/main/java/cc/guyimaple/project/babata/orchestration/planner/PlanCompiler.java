package cc.guyimaple.project.babata.orchestration.planner;

import cc.guyimaple.project.babata.capability.provider.BuiltinTool;
import java.util.*;
import java.util.regex.Pattern;

/** 校验声明式节点和受限引用，生成只含常量、路径和前驱标识的拓扑计划。 */
public final class PlanCompiler {
    private static final Pattern PATH = Pattern.compile(
            "\\$\\{(input\\.[a-zA-Z][a-zA-Z0-9_]*|steps\\.[a-zA-Z][a-zA-Z0-9_-]*\\.output(?:\\.[a-zA-Z_][a-zA-Z0-9_-]*)?)\\}");
    private static final Set<String> FORKS = Set.of("PARALLEL", "CONDITION");
    private PlanCompiler() {}

    /** 编译工作流，发布阶段检查全部候选。 */
    public static List<Map<String, Object>> compile(Map<String, Object> body) {
        require(Integer.valueOf(1).equals(body.get("schemaVersion")));
        var policy = object(body.get("policy"));
        keys(policy, "timeoutSeconds", "maxParallel", "allow", "target");
        limit(policy, "timeoutSeconds", 3600, 3600);
        limit(policy, "maxParallel", 2, 8);
        var allow = policy.getOrDefault("allow", List.of());
        require(allow instanceof List<?> list && list.stream().allMatch(ref -> ref instanceof String name && BuiltinTool.isDefault(name)));
        keys(body, "schemaVersion", "id", "version", "entry", "nodes", "edges", "policy", "layout");
        if (body.containsKey("id")) string(body, "id");
        if (body.containsKey("version")) limit(body, "version", 1, Integer.MAX_VALUE);
        var nodes = new LinkedHashMap<String, Map<String, Object>>();
        var parents = new HashMap<String, Map<String, String>>();
        var children = new HashMap<String, Set<String>>();
        for (var raw : array(body.get("nodes"), 64)) {
            var node = object(raw);
            var id = string(node, "id");
            require(id.matches("[a-zA-Z][a-zA-Z0-9_-]{0,63}") && !nodes.containsKey(id));
            nodes.put(id, normalize(node));
            parents.put(id, new LinkedHashMap<>());
            children.put(id, new HashSet<>());
        }
        // 布局只用于编辑器回显，禁止混入可执行节点参数。
        if (body.containsKey("layout")) {
            var layout = object(body.get("layout"));
            require(nodes.keySet().containsAll(layout.keySet()));
            for (var item : layout.values()) {
                var point = object(item);
                require(point.keySet().equals(Set.of("x","y")) && point.values().stream()
                        .allMatch(v -> v instanceof Number n && Math.abs(n.doubleValue())<=100000));
            }
        }
        for (var raw : array(body.get("edges"), 128)) {
            var edge = object(raw);
            keys(edge, "from", "to", "when");
            var from = string(edge, "from");
            var to = string(edge, "to");
            require(nodes.containsKey(from) && nodes.containsKey(to) && children.get(from).add(to));
            var when = edge.containsKey("when") ? string(edge, "when") : "";
            var type = nodes.get(from).get("type");
            require("CONDITION".equals(type) ? Set.of("true", "false").contains(when) : when.isEmpty());
            parents.get(to).put(from, when);
        }
        var entry = string(body, "entry");
        require(nodes.containsKey(entry) && parents.get(entry).isEmpty());
        var queue = new ArrayDeque<String>();
        queue.add(entry);
        var ordered = new ArrayList<Map<String, Object>>();
        var scopes = new HashMap<String, List<String>>();
        var ancestors = new HashMap<String, Set<String>>();
        int sinks = 0;
        while (!queue.isEmpty()) {
            var id = queue.remove();
            var node = nodes.get(id);
            var type = (String) node.get("type");
            var incoming = parents.get(id);
            var outgoing = children.get(id);
            if (outgoing.isEmpty()) sinks++;
            require(FORKS.contains(type) ? outgoing.size() >= 2 : outgoing.size() <= 1);
            if ("CONDITION".equals(type)) {
                require(outgoing.size() == 2 && outgoing.stream().map(c -> parents.get(c).get(id)).distinct().count() == 2);
            }
            // 每次分叉压入分支标识，汇合必须完整弹出同一次分叉，禁止跨分支输入。
            var scope = scope(id, incoming.keySet(), nodes, children, scopes);
            scopes.put(id, scope);
            var prior = new HashSet<String>();
            for (var p : incoming.keySet()) {
                prior.add(p);
                prior.addAll(ancestors.get(p));
            }
            ancestors.put(id, prior);
            var path = (String) node.get("path");
            if (path != null && path.startsWith("steps.")) {
                var source = path.split("\\.")[1];
                require(prior.contains(source) && scope.size() >= scopes.get(source).size()
                        && scope.subList(0, scopes.get(source).size()).equals(scopes.get(source)));
                // 普通节点只能引用文本，能力调用的结构化字段由契约校验。
                require("CALL".equals(nodes.get(source).get("type")) || path.split("\\.").length == 3 || path.endsWith(".text"));
            }
            // 声明式映射同样受分支可见性约束。
            if (node.containsKey("mapping")) {
                for (var value : object(node.get("mapping")).values()) {
                    var source = PlanBindings.source(value);
                    if (source!=null) require(prior.contains(source) && scope.size()>=scopes.get(source).size()
                            && scope.subList(0,scopes.get(source).size()).equals(scopes.get(source)));
                }
            }
            if (type.equals("WAIT_EVENT") || type.equals("APPROVAL")) require(scope.isEmpty());
            // 审批只确认最终成果，不隐式发布到外部服务。
            if (type.equals("APPROVAL")) require(outgoing.isEmpty() && string(policy, "target").length() <= 256);
            node.put("parents", incoming);
            ordered.add(node);
            for (var child : outgoing) if (scopes.keySet().containsAll(parents.get(child).keySet())) queue.add(child);
        }
        // 单入口、单出口且全部节点可达，环和孤立节点均无法完成排序。
        require(ordered.size() == nodes.size() && sinks == 1 && scopes.get(ordered.getLast().get("id")).isEmpty());
        require(policy.containsKey("target") == "APPROVAL".equals(ordered.getLast().get("type")));
        return ordered;
    }

    private static List<String> scope(String id, Set<String> parents, Map<String, Map<String, Object>> nodes,
                                      Map<String, Set<String>> children, Map<String, List<String>> scopes) {
        boolean join = "JOIN".equals(nodes.get(id).get("type"));
        require(join ? parents.size() >= 2 : parents.size() <= 1);
        if (parents.isEmpty()) return List.of();
        var first = parents.iterator().next();
        var path = new ArrayList<>(scopes.get(first));
        if (!join) {
            if (FORKS.contains(nodes.get(first).get("type"))) path.add(first + ":" + id);
            return path;
        }
        require(!path.isEmpty());
        var fork = path.removeLast().split(":")[0];
        var branches = new HashSet<String>();
        for (var p : parents) {
            var branch = new ArrayList<>(scopes.get(p));
            require(!branch.isEmpty() && !FORKS.contains(nodes.get(p).get("type")));
            var tip = branch.removeLast().split(":");
            require(branch.equals(path) && tip[0].equals(fork) && branches.add(tip[1]));
        }
        require(branches.equals(children.get(fork)));
        return path;
    }

    private static Map<String, Object> normalize(Map<String, Object> raw) {
        var type = string(raw, "type");
        var node = new HashMap<String, Object>();
        node.put("id", raw.get("id"));
        node.put("type", type);
        if (Set.of("PARALLEL", "JOIN").contains(type)) {
            keys(raw, "id", "type");
            return node;
        }
        var input = object(raw.get("input"));
        if (type.equals("CALL")) {
            keys(raw,"id","type","ref","input");
            node.put("ref",string(raw,"ref"));
            node.put("mapping",input);
            return node;
        }
        require(input.size() == 1);
        var key = input.keySet().iterator().next();
        var matcher = PATH.matcher(string(input, key));
        require(matcher.matches());
        node.put("path", matcher.group(1));
        switch (type) {
            case "AGENT" -> {
                keys(raw, "id", "type", "ref", "input");
                require(key.equals("text"));
                node.put("ref", agent(raw));
            }
            case "CONDITION" -> {
                keys(raw, "id", "type", "equals", "input");
                require(key.equals("value"));
                node.put("equals", string(raw, "equals"));
            }
            case "APPROVAL" -> {
                keys(raw, "id", "type", "input");
                require(key.equals("draft"));
            }
            case "WAIT_EVENT" -> {
                keys(raw, "id", "type", "ref", "input");
                require(key.equals("correlation") && Set.of("USER_INPUT", "TASK_COMPLETED").contains(string(raw, "ref")));
                node.put("ref", raw.get("ref"));
            }
            default -> throw new IllegalArgumentException();
        }
        return node;
    }

    private static String agent(Map<String, Object> raw) {
        var ref = string(raw, "ref");
        require(ref.matches("agent-connector:[1-9][0-9]{0,18}@1"));
        return ref;
    }

    /** 读取并约束策略整数，拒绝浮点和字符串隐式转换。 */
    public static int limit(Map<String, Object> policy, String key, int fallback, int max) {
        var value = policy.getOrDefault(key, fallback);
        require(value instanceof Integer n && n > 0 && n <= max);
        return (int) value;
    }

    private static String string(Map<String, Object> map, String key) {
        require(map.get(key) instanceof String s && !s.isBlank() && s.length() <= 512);
        return (String) map.get(key);
    }

    private static void keys(Map<String, Object> map, String... allowed) {
        require(Set.of(allowed).containsAll(map.keySet()));
    }

    private static List<?> array(Object value, int max) {
        require(value instanceof List<?> items && items.size() <= max);
        return (List<?>) value;
    }

    /** 在动态 JSON 边界只接受具有字符串字段名的对象。 */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> object(Object value) {
        require(value instanceof Map<?, ?> map && map.keySet().stream().allMatch(String.class::isInstance));
        return (Map<String, Object>) value;
    }

    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Invalid plan");
    }
}
