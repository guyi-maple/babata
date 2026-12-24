package cc.guyimaple.project.application;

import cc.guyimaple.project.babata.domain.task.ExecutionState;
import cc.guyimaple.project.babata.orchestration.DynamicPlan;
import cc.guyimaple.project.babata.task.domain.entity.TaskStepEntity;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** 验证模型输出只可访问当前运行的授权版本和同轮资产。 */
class DynamicPlanTest {
    private static final String AGENT = "agent:1@2";
    private static final String PLAN = """
            {"steps":[{"stepId":"image","ref":"comfy.image@1","dependsOn":[],"input":"landscape","deliverable":"PNG"},
                      {"stepId":"clip","ref":"video.compose@1","dependsOn":["image"],"input":"animate","deliverable":"MP4"}]}
            """;

    private Map<String,Object> snapshot() {
        return Map.of("dynamic",Map.of("planner",AGENT,"evaluator",AGENT,
                        "candidates",List.of(AGENT,"comfy.image@1","video.compose@1")),
                "plan",List.of(Map.of("ref",AGENT,"model",Map.of())),"input",Map.of("text","clip"),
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
        assertEquals("steps.v1_work_image.output.artifactId",plan.get(2).get("path"));
        for (var invalid : List.of(PLAN.replace("[\"image\"]","[]"),PLAN.replace("comfy.image@1","agent:2@3"),
                PLAN.replace("video.compose@1","mock.write@1"),PLAN.replace("clip","image"))) {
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
            rows.put(prefix+"evaluate",completed("{\"decision\":\"REPLAN\",\"reason\":\"retry\"}"));
            if (round<4) assertEquals("v"+(round+1)+"_planner",DynamicPlan.build(snapshot(),rows).getLast().get("id"));
        }
        var wait = DynamicPlan.build(snapshot(),rows).getLast();
        assertEquals("USER_INPUT", wait.get("ref"));
        assertEquals("v4_confirm", wait.get("id"));
    }

    @Test
    void refusesRepeatedRenderAfterRename() {
        var rows = Map.of("v1_planner", completed(PLAN),
                "v1_evaluate", completed("{\"decision\":\"REPLAN\",\"reason\":\"retry\"}"),
                "v2_planner", completed(PLAN.replace("clip","changed")));
        assertThrows(IllegalArgumentException.class, () -> DynamicPlan.build(snapshot(),rows));
    }
}
