package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.task.domain.entity.TaskEntity;
import tools.jackson.databind.json.JsonMapper;

import java.util.*;

/** 在既有策略 JSON 上定义版本化任务规格，用户要求与服务端执行、授权字段严格分离。 */
final class TaskSpec {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> FIELDS = Set.of("constraints", "delivery", "acceptance", "stop");

    private TaskSpec() {}

    /** 同一份规格用于修订与运行，避免在途运行读取后续修订。 */
    static Map<String,Object> snapshot(TaskEntity task) {
        var spec = new HashMap<>(task.getPolicySnapshot());
        spec.put("schemaVersion", 1);
        spec.put("objective", task.getObjective());
        spec.put("executor", task.getExecutorRef());
        spec.putIfAbsent("failurePolicy", "CONTINUE_NEXT_TRIGGER");
        var requirements = requirements(spec);
        requirements.putIfAbsent("acceptance", spec.getOrDefault("acceptance",List.of()));
        requirements.putIfAbsent("delivery",Map.of());
        requirements.putIfAbsent("constraints",Map.of());
        requirements.putIfAbsent("stop",Map.of());
        spec.remove("acceptance");
        spec.put("requirements",requirements);
        return spec;
    }

    static Map<String,Object> requirements(Map<String,Object> policy) {
        return JSON.convertValue(policy.getOrDefault("requirements", Map.of()),
                new tools.jackson.core.type.TypeReference<>() {});
    }

    static Map<String,Object> merge(Map<String,Object> policy, Map<String,Object> patch) {
        if (patch == null || patch.isEmpty() || !FIELDS.containsAll(patch.keySet()))
            throw new IllegalArgumentException();
        var result = requirements(policy);
        patch.forEach((field, value) -> {
            if (field.equals("acceptance")) {
                if (!(value instanceof List<?> list) || list.isEmpty()
                        || list.stream().anyMatch(v -> !(v instanceof String s) || s.isBlank()))
                    throw new IllegalArgumentException();
                result.put(field, list);
            } else if (field.equals("stop")) {
                // 停止条件由调度器强制执行，拒绝无法解释的条件。
                if (!(value instanceof Map<?,?> stop) || !stop.isEmpty() && (stop.size() != 1
                        || !(stop.get("maxRuns") instanceof Integer max) || max < 1 || max > 100000))
                    throw new IllegalArgumentException();
                result.put(field, stop);
            } else {
                if (!(value instanceof Map<?,?> fields)) throw new IllegalArgumentException();
                var merged = new TreeMap<String,Object>();
                if (result.get(field) instanceof Map<?,?> old) old.forEach((k,v) -> merged.put(k.toString(),v));
                fields.forEach((k,v) -> {
                    if (!(k instanceof String key) || key.isBlank()) throw new IllegalArgumentException();
                    if (v == null) merged.remove(key);
                    else merged.put(key,v);
                });
                result.put(field,merged);
            }
        });
        if (JSON.writeValueAsBytes(result).length > 8192) throw new IllegalArgumentException();
        return result;
    }

    /** 只把确认的文本要求附给文本流程，结构化能力保留原始 Schema 和授权参数。 */
    static String text(Map<String,Object> policy) {
        var input = policy.get("input").toString();
        var requirements = requirements(policy);
        requirements.remove("stop");
        var text = requirements.isEmpty() ? input : input + "\n已确认的任务要求：" + JSON.writeValueAsString(requirements);
        if (text.length() > 32000) throw new IllegalArgumentException();
        return text;
    }
}
