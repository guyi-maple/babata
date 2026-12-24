package cc.guyimaple.project.babata.planner.orchestration;

import cc.guyimaple.project.babata.provider.capability.BuiltinTool;
import java.util.*;
import java.util.regex.Pattern;

/** 校验声明式节点和受限引用，生成只含常量、路径和前驱标识的拓扑计划。 */
public final class PlanCompiler {
    private static final Pattern PATH = Pattern.compile(
            "\\$\\{(input\\.[a-zA-Z][a-zA-Z0-9_]*|steps\\.[a-zA-Z][a-zA-Z0-9_-]*\\.output(?:\\.[a-zA-Z_][a-zA-Z0-9_-]*)?)\\}");
    private static final Set<String> FORKS = Set.of("PARALLEL", "CONDITION");
    private PlanCompiler() {}

    /** 编译工作流或按关键词选择团队成员，发布阶段检查全部候选。 */
    public static List<Map<String, Object>> compile(Map<String, Object> body, boolean team, String request) {
        return compile(body,team,request,Map.of());
    }

    /** 用显式注册的兼容契约解析旧版节点，其余能力统一交给网关。 */
    public static List<Map<String,Object>> compile(Map<String,Object> body,boolean team,String request,
                                                    Map<String,Map<String,String>> adapters) {
        require(Integer.valueOf(1).equals(body.get("schemaVersion")));
        var policy = object(body.get("policy"));
        keys(policy, "tokenBudget", "timeoutSeconds", "maxSteps", "maxParallel", "maxDepth", "maxCalls", "allow", "target");
        if (policy.containsKey("tokenBudget")) {
            require(policy.get("tokenBudget") instanceof Integer n && n > 0 && n <= 131072);
        }
        limit(policy, "timeoutSeconds", 3600, 3600);
        limit(policy, "maxParallel", 2, 8);
        var max = limit(policy, "maxSteps", 20, 64);
        var allow = policy.getOrDefault("allow", List.of());
        require(allow instanceof List<?> list && list.stream().allMatch(ref -> ref instanceof String name
                && (BuiltinTool.isDefault(name) || ref.equals(adapters.getOrDefault(ref,Map.of()).get("approval")))));
        if (team) return supervisor(body, policy, request, max);
        if (body.containsKey("planner")) {
            require(((List<?>) allow).isEmpty());
            keys(body, "schemaVersion", "planner", "evaluator", "candidates", "policy");
            require(policy.containsKey("tokenBudget") && policy.containsKey("timeoutSeconds") && max >= 4);
            var pool = new LinkedHashSet<String>();
            pool.add(agent(Map.of("ref", string(body,"planner"))));
            pool.add(agent(Map.of("ref", string(body,"evaluator"))));
            var candidates = array(body.get("candidates"),16);
            require(!candidates.isEmpty());
            for (var ref : candidates) {
                require(ref instanceof String s && !s.isBlank());
                pool.add((String)ref);
            }
            return pool.stream().map(ref -> {
                var node = new HashMap<String,Object>(Map.of("id",ref,"ref",ref,"path","input.text","parents",Map.of()));
                if (ref.startsWith("agent:") || ref.startsWith("agent-connector:")) {
                    agent(node);
                    node.put("type","AGENT");
                } else node.put("type","CALL");
                return (Map<String,Object>)node;
            }).toList();
        }
        keys(body, "schemaVersion", "id", "version", "entry", "nodes", "edges", "policy", "layout");
        if (body.containsKey("id")) string(body, "id");
        if (body.containsKey("version")) limit(body, "version", 1, Integer.MAX_VALUE);
        var nodes = new LinkedHashMap<String, Map<String, Object>>();
        var parents = new HashMap<String, Map<String, String>>();
        var children = new HashMap<String, Set<String>>();
        for (var raw : array(body.get("nodes"), max)) {
            var node = object(raw);
            var id = string(node, "id");
            require(id.matches("[a-zA-Z][a-zA-Z0-9_-]{0,63}") && !nodes.containsKey(id));
            nodes.put(id, normalize(node, policy, adapters));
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
        for (var raw : array(body.get("edges"), max * 2)) {
            var edge = object(raw);
            keys(edge, "from", "to", "when");
            var from = string(edge, "from");
            var to = string(edge, "to");
            require(nodes.containsKey(from) && nodes.containsKey(to) && children.get(from).add(to));
            var when = edge.containsKey("when") ? string(edge, "when") : "";
            var type = nodes.get(from).get("type");
            require("CONDITION".equals(type) ? Set.of("true", "false").contains(when)
                    : "APPROVAL".equals(type) ? "approved".equals(when) : when.isEmpty());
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
                var producer = nodes.get(source);
                if (!"CALL".equals(producer.get("type")) && path.split("\\.").length==4 && !path.endsWith(".text"))
                    require(path.endsWith(".artifactId") && producer.containsKey("produces"));
                if (node.containsKey("consumes"))
                    require(path.endsWith(".artifactId") && node.get("consumes").equals(producer.get("produces")));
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
            if (type.equals("APPROVAL")) {
                require(outgoing.size() == 1);
                var publish = nodes.get(outgoing.iterator().next());
                require(publish.containsKey("approval") && path.equals(publish.get("path")));
            }
            if (node.containsKey("approval")) {
                require(outgoing.isEmpty() && incoming.size() == 1 && incoming.containsValue("approved"));
            }
            node.put("parents", incoming);
            ordered.add(node);
            for (var child : outgoing) if (scopes.keySet().containsAll(parents.get(child).keySet())) queue.add(child);
        }
        // 单入口、单出口且全部节点可达，环和孤立节点均无法完成排序。
        require(ordered.size() == nodes.size() && sinks == 1 && scopes.get(ordered.getLast().get("id")).isEmpty());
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

    private static Map<String, Object> normalize(Map<String, Object> raw, Map<String, Object> policy,
                                                  Map<String,Map<String,String>> adapters) {
        var type = string(raw, "type");
        var node = new HashMap<String, Object>();
        node.put("id", raw.get("id"));
        node.put("type", type);
        if (Set.of("PARALLEL", "JOIN").contains(type)) {
            keys(raw, "id", "type");
            return node;
        }
        var input = object(raw.get("input"));
        if (type.equals("CALL") || type.equals("TOOL") && !adapters.containsKey(raw.get("ref"))) {
            keys(raw,"id","type","ref","input");
            node.put("type","CALL");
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
            case "TOOL" -> {
                var ref = string(raw, "ref");
                var contract = adapters.get(ref);
                require(contract!=null && key.equals(contract.get("field")));
                node.putAll(contract);
                if (contract.containsKey("option")) {
                    var option = contract.get("option");
                    keys(raw,"id","type","ref","input",option);
                    node.put("options",Map.of(option,limit(raw,option,Integer.parseInt(contract.get("default")),
                            Integer.parseInt(contract.get("max")))));
                } else keys(raw,"id","type","ref","input");
                if (contract.containsKey("approval")) {
                    ref = contract.get("approval");
                    require(((List<?>)policy.getOrDefault("allow",List.of())).contains(ref));
                    require(string(policy,"target").length()<=256);
                }
                node.put("ref",ref);
            }
            case "AGENT" -> {
                keys(raw, "id", "type", "ref", "input");
                require(key.equals("text") || matcher.group(1).endsWith(".artifactId") && !adapters.isEmpty());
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

    private static List<Map<String, Object>> supervisor(Map<String, Object> body, Map<String, Object> policy,
                                                         String request, int max) {
        keys(body, "schemaVersion", "members", "policy");
        int depth = limit(policy, "maxDepth", 1, 4);
        int calls = limit(policy, "maxCalls", 1, 16);
        require(calls + 2 <= max && !policy.containsKey("target"));
        var selected = new ArrayList<Map<String, Object>>();
        var seen = new HashSet<String>();
        var parents = new LinkedHashMap<String, String>();
        selected.add(Map.of("id", "supervisor", "type", "PARALLEL", "parents", Map.of()));
        for (var item : array(body.get("members"), 16)) {
            var member = object(item);
            keys(member, "ref", "keyword");
            var ref = string(member,"ref");
            boolean nested = ref.matches("team:[1-9][0-9]{0,18}@[1-9][0-9]{0,18}");
            if (nested) require(depth > 1);
            else agent(member);
            require(seen.add(ref.split("@")[0]));
            var keyword = string(member, "keyword");
            if (request != null && (!request.contains(keyword) || parents.size() >= calls)) continue;
            var id = "delegate" + seen.size();
            selected.add(Map.of("id", id, "type", nested ? "TEAM" : "AGENT", "ref", ref, "path", "input.text",
                    "parents", Map.of("supervisor", "")));
            parents.put(id, "");
        }
        require(!parents.isEmpty());
        selected.add(Map.of("id", "result", "type", "JOIN", "parents", parents));
        return selected;
    }

    private static String agent(Map<String, Object> raw) {
        var ref = string(raw, "ref");
        require(ref.matches("agent:[1-9][0-9]{0,18}@[1-9][0-9]{0,18}|agent-connector:[1-9][0-9]{0,18}@1"));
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
