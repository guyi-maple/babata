package cc.guyimaple.project.babata.task.service;

import cc.guyimaple.project.babata.task.domain.entity.TaskWaitEntity;

/** 外部执行通道复用同一审批中心，消费批准时仅登记命令。 */
public interface ExternalApproval {
    /** 返回命令入队后的等待阶段，已有设备通道沿用原阶段名称。 */
    default String pendingPhase() {
        return "DEVICE";
    }

    /** 判断是否处理此能力版本。 */
    boolean supports(String kind);

    /** 验证精确授权、任务和目标，返回当前决策是否可用。 */
    boolean permitted(TaskWaitEntity wait);

    /** 同事务消费审批并提交到持久命令队列。 */
    void enqueue(TaskWaitEntity wait);

    /** 审批未产生调用时释放会话占用，保留原运行供审计。 */
    void release(TaskWaitEntity wait);

    /** 只按原调用号读取外部回执及计数。 */
    java.util.Map<String, Object> receipt(TaskWaitEntity wait);
}
