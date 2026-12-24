package cc.guyimaple.project.babata.orchestration.planner;

import cc.guyimaple.project.babata.orchestration.domain.entity.PlanVersionEntity;
import java.util.*;
import static cc.guyimaple.project.babata.orchestration.planner.PlanCompiler.*;

/** 将受限团队递归展开到同一运行，保留各层入口和汇合点。 */
public final class TeamGraph {
    private TeamGraph() {}

    /** 子团队共用父级权限与资源上限，按定义而非版本识别回调。 */
    public static List<Map<String,Object>> expand(long root, Map<String,Object> body, String text,
                                                  Map<String,PlanVersionEntity> versions) {
        var result = new ArrayList<Map<String,Object>>();
        append(body, text, versions, new HashSet<>(Set.of(root)), "", Map.of(), result);
        return result;
    }

    private static void append(Map<String,Object> body, String text, Map<String,PlanVersionEntity> versions,
                               Set<Long> stack, String prefix, Map<String,String> incoming,
                               List<Map<String,Object>> result) {
        var policy = object(body.get("policy"));
        var start = result.size();
        int calls = 0;
        var ends = new LinkedHashMap<String,String>();
        for (var node : compile(body, true, text)) {
            if (result.size() >= 64) throw new IllegalArgumentException();
            String id = prefix + node.get("id");
            var parents = Map.of(prefix + "supervisor", "");
            switch ((String) node.get("type")) {
                case "PARALLEL" -> result.add(Map.of("id", id, "parents", incoming, "type", "PARALLEL"));
                case "JOIN" -> result.add(Map.of("id", id, "parents", ends, "type", "JOIN"));
                case "TEAM" -> {
                    var child = versions.get(node.get("ref"));
                    if (child == null || !stack.add(child.getDefinitionId())) throw new IllegalArgumentException();
                    var inner = object(child.getBody().get("policy"));
                    // 不允许子图放宽外层限制，也不能借外层运行绕过子图自身的限制。
                    if (limit(policy,"maxDepth",1,4) <= limit(inner,"maxDepth",1,4)
                            || limit(policy,"maxParallel",2,8) > limit(inner,"maxParallel",2,8)
                            || limit(policy,"timeoutSeconds",3600,3600) > limit(inner,"timeoutSeconds",3600,3600)
                            || (int) policy.getOrDefault("tokenBudget",Integer.MAX_VALUE)
                            > (int) inner.getOrDefault("tokenBudget",Integer.MAX_VALUE)
                            || !((List<?>) policy.getOrDefault("allow",List.of())).containsAll(
                                    (List<?>) inner.getOrDefault("allow",List.of()))) throw new IllegalArgumentException();
                    int before = result.size();
                    append(child.getBody(), text, versions, stack, id + "_", parents, result);
                    var entry = new HashMap<>(result.get(before));
                    entry.put("ref", node.get("ref"));
                    entry.put("grant", child.getGrantId().toString());
                    entry.put("revision", child.getRevision());
                    result.set(before, entry);
                    ends.put(id + "_result", "");
                    stack.remove(child.getDefinitionId());
                }
                default -> {
                    var leaf = new HashMap<>(node);
                    leaf.put("id",id);
                    leaf.put("parents",parents);
                    result.add(leaf);
                    ends.put(id,"");
                }
            }
        }
        // 发布时检查全部候选，运行时按实际委派次数计入嵌套调用。
        for (var node : result.subList(start,result.size())) if (node.containsKey("ref")) calls++;
        if (result.size()-start > limit(policy,"maxSteps",20,64)
                || text != null && calls > limit(policy,"maxCalls",1,16)) throw new IllegalArgumentException();
    }
}
