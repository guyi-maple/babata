package cc.guyimaple.project.application;

import cc.guyimaple.project.babata.planner.orchestration.PlanAdapter;
import java.util.Map;

/** 只在显式导入的旧版工作流回归环境提供历史模板。 */
class CompatibilityFixture implements PlanAdapter {
    /** 由扩展决定单字段输入、交付物、审批别名及所需授权。 */
    public Map<String,Map<String,String>> contracts() {
        var write = Map.of("field","draft","approval","mock.write@1");
        return Map.of("mock.write@1",write,"feishu.doc.publish@1",write,
                "asr.transcribe@1",Map.of("scope","asr.transcribe","field","audioId","produces","text/plain"));
    }
}
