package cc.guyimaple.project.babata.task.domain;

import cc.guyimaple.project.babata.common.domain.StepAttempt;

/** 执行已获租约的单个步骤，由调度器负责提交结果。 */
public interface StepExecutor {
    /** 使用固定版本和输入引用执行一次尝试，返回执行结果或脱敏失败原因。 */
    StepOutcome execute(StepAttempt attempt);
}
