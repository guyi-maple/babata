package cc.guyimaple.project.babata.orchestration.planner;

import cc.guyimaple.project.babata.task.domain.enums.ExecutionState;
import cc.guyimaple.project.babata.task.domain.entity.TaskStepEntity;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;
import static cc.guyimaple.project.babata.orchestration.planner.PlanCompiler.*;

/** 只根据冻结的授权目录与已完成输出重建 DAG，模型无法指定执行器配置。 */
public final class DynamicPlan {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private DynamicPlan() {}

    /** 根据评估结果追加下一轮，重放时使用稳定的逻辑标识。 */
    public static List<Map<String,Object>> build(Map<String,Object> snapshot, Map<String,TaskStepEntity> rows) {
        var config = object(snapshot.get("dynamic"));
        var policy = object(snapshot.get("policy"));
        int max = limit(policy,"maxSteps",20,64);
        var pool = new HashMap<String,Map<String,Object>>();
        for (var item : (List<?>) snapshot.get("plan")) pool.put((String)object(item).get("ref"), object(item));
        var plan = new ArrayList<Map<String,Object>>();
        String objective = (String) object(snapshot.get("input")).get("text");
        String feedback = "";
        Map<String,String> previous = Map.of();
        var completed = new LinkedHashMap<String,String>();
        var evidence = new LinkedHashMap<String,String>();
        var catalog = new TreeMap<String,Object>();
        pool.forEach((ref,n) -> {
            if (n.containsKey("contract")) catalog.put(ref,n.get("contract"));
        });
        int calls = limit(policy,"maxCalls",64,64);
        var usage = new HashMap<String,Map<String,String>>();
        for (int round = 1; round <= 4; round++) {
            String prefix = "v" + round + "_";
            String planner = prefix + "planner";
            String evaluate = prefix + "evaluate";
            String prompt = "只返回 JSON 对象，steps 为数组。每项包含 stepId、ref、input、deliverable（交付标准）、dependsOn（同轮 ID 数组）。"
                    + "助手输入为字符串，能力输入为对象，可引用 ${input.text} 和 ${steps.ID.output.字段}。历史成功结果用完整 ID。只修补缺失部分。"
                    + "候选 " + config.get("candidates") + " 契约 " + JSON.writeValueAsString(catalog)
                    + "，剩余步骤 " + (max-plan.size()-3)
                    + "，预算 " + policy.get("tokenBudget") + "，总时限秒 " + policy.get("timeoutSeconds")
                    + "，目标 " + objective + "，反馈 " + feedback + outputs(completed,rows);
            plan.add(agent(pool.get(config.get("planner")), planner, previous, prompt));
            if (!done(rows.get(planner))) return plan;
            var raw = parse(rows.get(planner));
            if (raw.size()!=1 || !(raw.get("steps") instanceof List<?> steps) || steps.isEmpty()) throw new IllegalArgumentException();
            if (plan.size()+steps.size()+2>max || plan.size()+steps.size()+1>calls)
                return pause(plan,planner,rows,completed);

            var pending = new LinkedHashMap<String,Map<String,Object>>();
            for (var item : steps) {
                var step = object(item);
                String id = field(step,"stepId");
                if (!id.matches("[a-zA-Z][a-zA-Z0-9_-]{0,47}") || pending.put(id,step)!=null
                        || !((List<?>)config.get("candidates")).contains(field(step,"ref"))
                        || !step.keySet().equals(Set.of("stepId","ref","input","dependsOn","deliverable")))
                    throw new IllegalArgumentException();
            }
            var complete = new LinkedHashMap<String,String>();
            var all = new LinkedHashMap<String,String>();
            // 允许乱序输入。每轮至少消去一个节点，否则存在环或未知前驱。
            while (!pending.isEmpty()) {
                int size = pending.size();
                for (var it = pending.entrySet().iterator(); it.hasNext();) {
                    var entry = it.next();
                    var step = entry.getValue();
                    if (!(step.get("dependsOn") instanceof List<?> deps) || deps.size()>steps.size()
                            || new HashSet<>(deps).size()!=deps.size()) throw new IllegalArgumentException();
                    if (!complete.keySet().containsAll(deps)) continue;
                    var parents = new LinkedHashMap<String,String>();
                    for (var dep : deps) parents.put(complete.get(dep),"");
                    String id = prefix + "work_" + entry.getKey();
                    var ref = field(step,"ref");

                    var deliverable = field(step,"deliverable");
                    var links = parents.isEmpty() ? Map.of(planner,"") : parents;
                    var frozen = pool.get(ref);
                    if (frozen==null || !frozen.containsKey("contract") && !frozen.containsKey("model"))
                        throw new IllegalArgumentException();
                    evidence.put(id,deliverable);
                    if (frozen.containsKey("contract")) {
                        var mapping = new TreeMap<>(object(step.get("input")));
                        // 同轮只允许显式依赖，跨轮只允许读取已交付的历史值。
                        for (var item : mapping.entrySet()) {
                            var source = PlanBindings.source(item.getValue());
                            if (source==null) continue;
                            if (deps.contains(source)) {
                                item.setValue(item.getValue().toString().replace("steps."+source+".","steps."+complete.get(source)+"."));
                            } else if (!completed.containsKey(source) || !done(rows.get(source))) throw new IllegalArgumentException();
                        }
                        var operation = cc.guyimaple.project.babata.capability.provider.CapabilityBinding.digest(JSON.valueToTree(mapping));
                        var keys = usage.computeIfAbsent(ref,ignored -> new HashMap<>());
                        var original = keys.putIfAbsent(operation,id);
                        // 引用已成功的原行，不给模型改名后的同一操作创建新步骤或消耗新额度。
                        if (original!=null && completed.containsKey(original) && done(rows.get(original))) {
                            evidence.remove(id);
                            complete.put(entry.getKey(),original);
                            all.put(original,"");
                            it.remove();
                            continue;
                        }
                        if (keys.size()>(int)frozen.get("quota")) return pause(plan,planner,rows,completed);
                        var call = new HashMap<>(frozen);
                        call.remove("path");
                        call.putAll(Map.of("id",id,"parents",links,"mapping",mapping,"deliverable",deliverable));
                        plan.add(call);
                    } else {
                        plan.add(agent(frozen,id,links,field(step,"input")+"\n交付物 "+deliverable+outputs(parents,rows)));
                    }
                    complete.put(entry.getKey(),id);
                    all.put(id,"");
                    it.remove();
                }
                if (size == pending.size()) throw new IllegalArgumentException();
            }
            PlanBindings.verify(plan,object(snapshot.get("input")));
            completed.putAll(all);
            plan.add(agent(pool.get(config.get("evaluator")), evaluate, all,
                    "仅返回 JSON 对象，禁止 Markdown，仅含 decision 和非空字符串 reason，decision 取 PASS/FAIL/REPLAN/USER_INPUT。依据交付标准和证据评估，失败项不得通过。目标 " + objective + " 标准 " + JSON.writeValueAsString(evidence) + outputs(completed,rows)));
            if (!done(rows.get(evaluate))) return plan;
            var result = parse(rows.get(evaluate));
            if (result.size()!=2) throw new IllegalArgumentException();
            feedback = field(result,"reason");
            var decision = field(result,"decision");
            if ("PASS".equals(decision) && all.keySet().stream().anyMatch(k -> !done(rows.get(k))
                    || Objects.toString(rows.get(k).getOutput().get("text"),"").isBlank())) decision="REPLAN";
            // 最多三次局部重规划，剩余步数不足时也交由用户决定是否接受已有成果。
            if ("REPLAN".equals(decision) && (round == 4 || plan.size()+4 > max || plan.size()+3>calls)) decision = "USER_INPUT";
            switch (decision) {
                case "PASS" -> {
                    plan.add(Map.of("id","result","type","JOIN","parents",Map.copyOf(completed)));
                    return plan;
                }
                case "USER_INPUT" -> {
                    String wait = prefix + "confirm";
                    if (plan.size()+2 > max || completed.keySet().stream().noneMatch(k -> done(rows.get(k)))) wait = "result";
                    plan.add(Map.of("id",wait,"type","WAIT_EVENT","ref","USER_INPUT",
                            "prompt","confirm-" + rows.get(evaluate).getId(),"parents",Map.of(evaluate,""),
                            "confirmedOutput",outputs(completed, rows)));
                    if ("result".equals(wait) || !done(rows.get(wait))) return plan;
                    plan.add(Map.of("id","result","type","JOIN","parents",Map.copyOf(completed)));
                    return plan;
                }
                case "REPLAN" -> {
                    // 只追加本轮差量，原行和外部作业保持不变。
                    previous = Map.of(evaluate,"");
                }
                case "FAIL" -> throw new IllegalStateException("EVALUATION_FAILED");
                default -> throw new IllegalArgumentException();
            }
        }
        throw new IllegalArgumentException();
    }

    private static List<Map<String,Object>> pause(List<Map<String,Object>> plan,String planner,
                Map<String,TaskStepEntity> rows,Map<String,String> completed) {
        // 超限轮次整轮不派发，不把部分合法前缀误当作已获准计划。
        while (!planner.equals(plan.getLast().get("id"))) plan.removeLast();
        plan.add(Map.of("id","result","type","WAIT_EVENT","ref","USER_INPUT","parents",Map.of(planner,""),
                "prompt","confirm-"+rows.get(planner).getId(),"confirmedOutput",outputs(completed,rows)));
        return plan;
    }

    private static Map<String,Object> agent(Map<String,Object> frozen,String id,Map<String,String> parents,String prompt) {
        return Map.of("type","AGENT","ref",frozen.get("ref"),"model",frozen.get("model"),
                "id",id,"parents",parents,"prompt",prompt);
    }

    private static String outputs(Map<String,String> parents,Map<String,TaskStepEntity> rows) {
        var results = new TreeMap<String,Object>();
        for (var key : parents.keySet()) {
            var row = rows.get(key);
            if (done(row)) results.put(key,row.getOutput().get("text"));
            else if (row!=null) results.put(key,Map.of("state",row.getStatus(),"reason",Objects.toString(row.getReason(),"")));
        }
        return results.isEmpty() ? "" : "\n前驱输出 " + JSON.writeValueAsString(results);
    }

    private static boolean done(TaskStepEntity row) {
        return row != null && row.getStatus()==ExecutionState.SUCCEEDED;
    }

    private static Map<String,Object> parse(TaskStepEntity row) {
        return object(JSON.readValue(field(row.getOutput(),"text"),Map.class));
    }

    private static String field(Map<String,Object> map,String key) {
        if (!(map.get(key) instanceof String text) || text.isBlank() || text.length()>32000 || text.indexOf(0)>=0)
            throw new IllegalArgumentException();
        return text;
    }
}
