package cc.guyimaple.project.babata.task.domain.dto;

/** 约束集群内活跃租约和单步最大尝试次数，单任务沿用不重入策略。 */
public record SchedulerLimits(int global, int owner, int model, int maxAttempts) {
    /** 启动时拒绝无效配置，避免无限重试或阻断整个队列。 */
    public SchedulerLimits {
        if (global < 1 || owner < 1 || model < 1 || maxAttempts < 1 || maxAttempts > 20) {
            throw new IllegalArgumentException("Invalid scheduler limits");
        }
    }
}
