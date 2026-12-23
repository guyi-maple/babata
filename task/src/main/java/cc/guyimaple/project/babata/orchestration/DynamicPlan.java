package cc.guyimaple.project.babata.orchestration;

import cc.guyimaple.project.babata.task.domain.entity.TaskStepEntity;
import cc.guyimaple.project.babata.domain.task.ExecutionState;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;
import static cc.guyimaple.project.babata.orchestration.PlanCompiler.*;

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
        for (int round = 1; round <= 4; round++) {
            String prefix = "v" + round + "_";
            String planner = prefix + "planner";
            String evaluate = prefix + "evaluate";
            String prompt = "仅返回 JSON {steps:[{stepId,ref,input,dependsOn,deliverable}]}。依赖用 ID 数组，输出自动附到后继输入。"
                    + "视频和浮雕必须仅依赖一张生成图片，自动使用图片资产。可用版本 " + config.get("candidates") + "，剩余步骤 " + (max-plan.size()-3)
                    + "，预算 " + policy.get("tokenBudget") + "，总时限秒 " + policy.get("timeoutSeconds")
                    + "，目标 " + objective + "，反馈 " + feedback;
            plan.add(agent(pool.get(config.get("planner")), planner, previous, prompt));
            if (!done(rows.get(planner))) return plan;
            var raw = parse(rows.get(planner));
            if (raw.size()!=1 || !(raw.get("steps") instanceof List<?> steps) || steps.isEmpty()
                    || plan.size()+steps.size()+2 > max) throw new IllegalArgumentException();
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
                    var input = field(step,"input");
                    var deliverable = field(step,"deliverable");
                    var links = parents.isEmpty() ? Map.of(planner,"") : parents;
                    if (!FILES.containsKey(ref)) {
                        plan.add(agent(pool.get(ref),id,links,input + "\n交付物 " + deliverable + outputs(parents,rows)));
                    } else if (ref.equals("comfy.image@1")) {
                        plan.add(Map.of("id",id,"type","TOOL","ref",ref,"parents",links,
                                "prompt",input + outputs(parents,rows)));
                    } else {
                        // 模型不能指定任意资产 ID，只能引用同轮已授权的图像前驱。
                        if (deps.size()!=1 || plan.stream().noneMatch(n -> parents.containsKey(n.get("id"))
                                && "comfy.image@1".equals(n.get("ref")))) throw new IllegalArgumentException();
                        plan.add(Map.of("id",id,"type","TOOL","ref",ref,"parents",links,
                                "path","steps."+parents.keySet().iterator().next()+".output.artifactId"));
                    }
                    complete.put(entry.getKey(),id);
                    all.put(id,"");
                    it.remove();
                }
                if (size == pending.size()) throw new IllegalArgumentException();
            }
            plan.add(agent(pool.get(config.get("evaluator")), evaluate, all,
                    "仅返回 JSON {decision,reason}，decision 取 PASS/FAIL/REPLAN/USER_INPUT。目标 " + objective + outputs(all,rows)));
            if (!done(rows.get(evaluate))) return plan;
            var result = parse(rows.get(evaluate));
            if (result.size()!=2) throw new IllegalArgumentException();
            feedback = field(result,"reason");
            switch (field(result,"decision")) {
                case "PASS" -> {
                    plan.add(Map.of("id","result","type","JOIN","parents",all));
                    return plan;
                }
                case "USER_INPUT" -> {
                    String wait = prefix + "confirm";
                    if (plan.size()+2 > max) throw new IllegalArgumentException();
                    plan.add(Map.of("id",wait,"type","WAIT_EVENT","ref","USER_INPUT",
                            "prompt","confirm-" + rows.get(evaluate).getId(),"parents",Map.of(evaluate,"")));
                    if (!done(rows.get(wait))) return plan;
                    plan.add(Map.of("id","result","type","JOIN","parents",all));
                    return plan;
                }
                case "REPLAN" -> {
                    if (round == 4 || plan.size()+4>max) throw new IllegalArgumentException();
                    previous = Map.of(evaluate,"");
                }
                case "FAIL" -> throw new IllegalStateException("EVALUATION_FAILED");
                default -> throw new IllegalArgumentException();
            }
        }
        throw new IllegalArgumentException();
    }

    private static Map<String,Object> agent(Map<String,Object> frozen,String id,Map<String,String> parents,String prompt) {
        return Map.of("type","AGENT","ref",frozen.get("ref"),"model",frozen.get("model"),
                "id",id,"parents",parents,"prompt",prompt);
    }

    private static String outputs(Map<String,String> parents,Map<String,TaskStepEntity> rows) {
        var results = new TreeMap<String,Object>();
        for (var key : parents.keySet()) if (done(rows.get(key))) results.put(key,rows.get(key).getOutput().get("text"));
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
