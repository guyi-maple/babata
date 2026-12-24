package cc.guyimaple.project.babata.task.service;

import cc.guyimaple.project.babata.common.domain.StepAttempt;

/** 按步骤尝试持久化执行进度和模型额度。 */
public interface ExecutionJournal {
    /** 调用前原子预留，失租、额度不足或重复调用均不放行。 */
    boolean reserve(StepAttempt attempt, int call, long tokens);

    /** 按真实用量结算一次，重复通知不再扣费。 */
    void settle(StepAttempt attempt, int call, long tokens);

    /** 写入仍持有执行权的尝试所产生的部分文本。 */
    void progress(StepAttempt attempt, String text);

    /** 在同一逻辑步骤下保存已完成的框架工具轮次。 */
    void save(StepAttempt attempt, String key, String state);

    /** 恢复同一账户、运行和步骤的最新框架状态。 */
    String restore(StepAttempt attempt);
}
