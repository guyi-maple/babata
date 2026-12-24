package cc.guyimaple.project.application;

import cc.guyimaple.project.babata.capability.service.PlanTransform;
import java.util.Map;

/** 仅为历史图的测试生成合成转写数据。 */
class TransformFixture implements PlanTransform {
    /** 关联测试节点的操作版本。 */
    public String ref() { return "asr.transcribe@1"; }

    /** 不接入任何外部服务。 */
    public Map<String,Object> apply(long owner,String input) {
        return Map.of("artifactId","mock-transcript:"+input,"text","模拟转写 "+input);
    }
}
