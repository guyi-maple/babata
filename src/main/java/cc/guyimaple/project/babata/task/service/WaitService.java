package cc.guyimaple.project.babata.task.service;

import cc.guyimaple.project.babata.task.domain.entity.TaskRunEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskStepEntity;

/** 负责在任务事务内登记前置条件，并在独立事务内推进消息。 */
public interface WaitService {
    /** 为新保存的步骤建立订阅或审批，未配置时保持可领取。 */
    void register(TaskRunEntity run, TaskStepEntity step);

    /** 批量投递并按消费者去重。 */
    void deliver();

    /** 最多推进一条可恢复或到期的订阅。 */
    boolean resume();
}
