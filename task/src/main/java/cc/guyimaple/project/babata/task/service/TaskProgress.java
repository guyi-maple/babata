package cc.guyimaple.project.babata.task.service;

import cc.guyimaple.project.babata.domain.task.TaskApproval;
import cc.guyimaple.project.babata.domain.task.TaskEffect;
import java.util.Map;

/** 持续任务的显式授权与外部写入账本，文本执行器无法自行批准。 */
public interface TaskProgress {
    /** 保存本人确认的偏好与调用范围，更新必须带最新版本。 */
    void approve(long task, long version, TaskApproval approval);

    /** 立即阻止后续写入，保留历史回执。 */
    void revoke(long task, long version);

    /** 查询当前偏好、任务游标、授权余量和指定业务对象的状态。 */
    Map<String,Object> read(long task, String key);

    /** 调用前独立提交占用记录，仅首次返回 SEND，未知结果只允许对账。 */
    String reserve(long task, TaskEffect effect);

    /** 记录已验证的外部回执、结果引用和新游标，同键不得覆盖。 */
    void settle(long task, TaskEffect effect, String receipt, String result, String cursor);
}
