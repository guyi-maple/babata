package cc.guyimaple.project.application;

import cc.guyimaple.project.babata.domain.task.ExecutionState;
import cc.guyimaple.project.babata.orchestration.DynamicPlan;
import cc.guyimaple.project.babata.task.domain.entity.TaskStepEntity;
import org.junit.jupiter.api.Test;
import java.util.*;
import cc.guyimaple.project.babata.capability.*;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** 验证模型输出只可访问当前运行的授权版本和同轮资产。 */
class DynamicPlanTest {
    private static final String AGENT = "agent:1@2";
    private static final String PLAN = """
            {"steps":[{"stepId":"sink","ref":"sink@2","dependsOn":["source"],
                       "input":{"items":"${steps.source.output.objects}"},"deliverable":"result"},
                      {"stepId":"source","ref":"source@5","dependsOn":[],"input":{},"deliverable":"files"}]}
            """;

    private Map<String,Object> contract(String ref,String direction,String field,String media) {
        var json = JsonMapper.builder().build();
        var schema = json.valueToTree(Map.of("type","object","properties",Map.of(field,Map.of("type","array"))));
        var empty = json.valueToTree(Map.of("type","object"));
        var asset = new AssetConstraint(direction,field,media,1,2,1024);
        var policy = new CapabilityPolicy("temporary",ref,List.of(asset),"READ_ONLY","LOW",List.of(),
                "SYNC",30,true,false,false,"REPLAY");
        var c = CapabilityBinding.candidate(1,ref,"PROVIDER",ref,ref,"INPUT".equals(direction)?schema:empty,
                "OUTPUT".equals(direction)?schema:empty,"AVAILABLE",null,null,null,null,policy);
        return Map.of("ref",ref,"type","CALL","contract",json.convertValue(c,Map.class),"quota",2,"publication","1");
    }

    private Map<String,Object> snapshot() {
        return snapshot("application/octet-stream");
    }

    private Map<String,Object> snapshot(String media) {
        return Map.of("dynamic",Map.of("planner",AGENT,"evaluator",AGENT,
                        "candidates",List.of(AGENT,"source@5","sink@2")),
                "plan",List.of(Map.of("ref",AGENT,"model",Map.of()),
                        contract("source@5","OUTPUT","objects","application/octet-stream"),
                        contract("sink@2","INPUT","items",media)),"input",Map.of("text","goal"),
                "policy",Map.of("tokenBudget",8000,"timeoutSeconds",60,"maxSteps",32));
    }

    private TaskStepEntity completed(String output) {
        var row = new TaskStepEntity();
        row.setStatus(ExecutionState.SUCCEEDED);
        row.setOutput(Map.of("text",output));
        return row;
    }

    @Test
    void validatesArtifactDependencies() {
        var plan = DynamicPlan.build(snapshot(),Map.of("v1_planner",completed(PLAN)));
        assertEquals(Map.of("items","${steps.v1_work_source.output.objects}"),plan.get(2).get("mapping"));
        assertThrows(IllegalArgumentException.class,()->DynamicPlan.build(snapshot("text/plain"),Map.of("v1_planner",completed(PLAN))));
        for (var invalid : List.of(PLAN.replace("[\"source\"]","[]"),PLAN.replace("source@5","agent:2@3"),
                PLAN.replace("sink@2","unknown@1"),PLAN.replace("output.objects","output.missing"))) {
            assertThrows(IllegalArgumentException.class,()->DynamicPlan.build(snapshot(),Map.of("v1_planner",completed(invalid))));
        }
    }

    @Test
    void noFourthReplan() {
        var rows = new HashMap<String,TaskStepEntity>();
        for (int round=1;round<=4;round++) {
            String prefix = "v"+round+"_";
            rows.put(prefix+"planner",completed("""
                    {"steps":[{"stepId":"review","ref":"agent:1@2","dependsOn":[],"input":"review","deliverable":"notes"}]}
                    """));
            rows.put(prefix+"work_review",completed("notes "+round));
            rows.put(prefix+"evaluate",completed("{\"decision\":\"REPLAN\",\"reason\":\"retry\"}"));
            if (round<4) assertEquals("v"+(round+1)+"_planner",DynamicPlan.build(snapshot(),rows).getLast().get("id"));
        }
        var wait = DynamicPlan.build(snapshot(),rows).getLast();
        assertEquals("USER_INPUT", wait.get("ref"));
        assertEquals("v4_confirm", wait.get("id"));
        // 若没有一份成功成果可供汇合，人工决定本身必须是出口。
        for (int i=1;i<=4;i++) rows.remove("v"+i+"_work_review");
        var empty = DynamicPlan.build(snapshot(),rows).getLast();
        assertEquals("USER_INPUT",empty.get("ref"));
        assertEquals("result",empty.get("id"));
    }

    @Test
    void overLimitPausesBeforePartialDelivery() {
        var snapshot = new HashMap<>(snapshot());
        snapshot.put("policy",Map.of("tokenBudget",8000,"timeoutSeconds",60,"maxSteps",4));
        var plan = DynamicPlan.build(snapshot,Map.of("v1_planner",completed(PLAN)));
        assertEquals(2,plan.size());
        assertEquals("USER_INPUT",plan.getLast().get("ref"));
    }
}
