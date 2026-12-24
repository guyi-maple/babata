package cc.guyimaple.project.babata.task.domain.enums;

/** 约束持久运行与步骤共享的状态迁移，版本冲突由持久层检测。 */
public enum ExecutionState {
    QUEUED, RUNNING, WAITING_EVENT, WAITING_USER, RETRY_WAIT, CANCEL_REQUESTED,
    SUCCEEDED, FAILED, CANCELLED;

    /** 校验目标状态，拒绝跳过领取、非法恢复或改写终态。 */
    public ExecutionState transitionTo(ExecutionState next) {
        boolean allowed = switch (this) {
            case QUEUED -> next == RUNNING || next == CANCELLED || next == FAILED;
            case RUNNING -> next == WAITING_EVENT || next == WAITING_USER || next == RETRY_WAIT
                    || next == CANCEL_REQUESTED || next == SUCCEEDED || next == FAILED;
            case WAITING_USER -> next == WAITING_EVENT || next == QUEUED || next == CANCELLED || next == FAILED;
            case WAITING_EVENT, RETRY_WAIT -> next == QUEUED || next == CANCELLED || next == FAILED;
            case CANCEL_REQUESTED -> next == CANCELLED;
            case SUCCEEDED, FAILED, CANCELLED -> false;
        };
        if (!allowed) throw new IllegalStateException(this + " -> " + next);
        return next;
    }

    /** 执行中先请求协作中断，尚未执行时直接取消，重复请求保持当前结果。 */
    public ExecutionState requestCancellation() {
        return switch (this) {
            case RUNNING -> transitionTo(CANCEL_REQUESTED);
            case QUEUED, WAITING_EVENT, WAITING_USER, RETRY_WAIT -> transitionTo(CANCELLED);
            default -> this;
        };
    }
}
