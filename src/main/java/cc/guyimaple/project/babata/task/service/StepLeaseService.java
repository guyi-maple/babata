package cc.guyimaple.project.babata.task.service;

import cc.guyimaple.project.babata.common.domain.StepAttempt;
import cc.guyimaple.project.babata.task.domain.StepOutcome;
import java.util.Optional;

/** 将领取、续租和结果提交划分为独立短事务。 */
public interface StepLeaseService {
    /** 按到期时间和步骤编号领取一步，记录本次尝试及递增的隔离令牌。 */
    Optional<StepAttempt> claim(String worker, int seconds);

    /** 仅为未过期且未取消的当前持有者延长租约。 */
    boolean renew(StepAttempt attempt, int seconds);

    /** 校验执行权和总截止时间，阻止过期工作线程启动调用。 */
    boolean active(StepAttempt attempt);

    /** 原子提交尝试、步骤与运行结果，过期或被替换的持有者返回 false。 */
    boolean finish(StepAttempt attempt, StepOutcome outcome);
}
