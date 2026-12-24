package cc.guyimaple.project.babata.task.domain.enums;

/** 长期任务的生命周期独立于单次运行。 */
public enum TaskState {
    ACTIVE, PAUSED, CANCELLED;

    /** 仅允许活动与暂停之间切换，取消后不能重新启用。 */
    public TaskState transitionTo(TaskState next) {
        boolean allowed = switch (this) {
            case PAUSED -> next == ACTIVE || next == CANCELLED;
            case ACTIVE -> next == PAUSED || next == CANCELLED;
            case CANCELLED -> false;
        };
        if (!allowed) throw new IllegalStateException(this + " -> " + next);
        return next;
    }
}
