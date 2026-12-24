package cc.guyimaple.project.babata.task.domain.enums;

/** 长期任务的生命周期独立于单次运行。 */
public enum TaskState {
    DRAFT, ACTIVE, PAUSED, COMPLETED, CANCELLED, ARCHIVED;

    /** 启用或暂停未来触发，结束的任务仅允许归档。 */
    public TaskState transitionTo(TaskState next) {
        boolean allowed = switch (this) {
            case PAUSED -> next == ACTIVE || next == COMPLETED || next == CANCELLED;
            case DRAFT -> next == ACTIVE || next == CANCELLED;
            case ACTIVE -> next == PAUSED || next == COMPLETED || next == CANCELLED;
            case COMPLETED, CANCELLED -> next == ARCHIVED;
            case ARCHIVED -> false;
        };
        if (!allowed) throw new IllegalStateException(this + " -> " + next);
        return next;
    }
}
