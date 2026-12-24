package cc.guyimaple.project.babata.task.service;

import tools.jackson.databind.JsonNode;
import java.util.*;

/** 账户能力发布与显式审批调用。 */
public interface CapabilityGateway {
    /** 查看发布版本和剩余额度。 */
    List<Map<String,Object>> publications();
    /** 带版本条件发布或撤销。 */
    Map<String,Object> publish(JsonNode request);
    /** 生成待确认调用或重放已有回执。 */
    Map<String,Object> prepare(String key, JsonNode request);
    /** 审批固定输入，最多投递一次。 */
    Map<String,Object> decide(long id, JsonNode request);
    /** 读取原回执或请求取消，禁止重新投递。 */
    Map<String,Object> inspect(long id, boolean cancel);
    /** 预检候选与输入，返回需要锁定的发布修订。 */
    long preflight(String ref, String binding, JsonNode input);

    /** 在持租的任务身份内运行已确认步骤，回执轮询复用同一操作键。 */
    cc.guyimaple.project.babata.task.domain.StepOutcome executeApproved(
            cc.guyimaple.project.babata.common.domain.StepAttempt attempt);

}
