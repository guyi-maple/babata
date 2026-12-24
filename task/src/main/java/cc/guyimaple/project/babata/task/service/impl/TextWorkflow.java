package cc.guyimaple.project.babata.task.service.impl;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 将配置和会话委派共用的文本步骤编译为固定输入输出的串行图。 */
final class TextWorkflow {
    private TextWorkflow() {}

    static Map<String,Object> build(List<String> refs, int budget) {
        // 只从白名单引用生成串行 DSL，路径和依赖由服务端生成。
        var nodes = new ArrayList<Map<String,Object>>();
        var edges = new ArrayList<Map<String,String>>();
        for (var ref : refs) {
            int i = nodes.size();
            var input = i == 0 ? "${input.text}" : "${steps.s" + i + ".output.text}";
            nodes.add(Map.of("id", "s" + (i+1), "type", "AGENT", "ref", ref, "input", Map.of("text", input)));
            if (i > 0) edges.add(Map.of("from", "s" + i, "to", "s" + (i+1)));
        }
        return Map.of("schemaVersion", 1, "entry", "s1", "nodes", nodes, "edges", edges,
                "policy", Map.of("tokenBudget", budget));
    }
}
