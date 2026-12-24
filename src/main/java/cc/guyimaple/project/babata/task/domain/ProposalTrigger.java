package cc.guyimaple.project.babata.task.domain;

/** 记录用户要求的触发方式。定时使用六字段表达式和时区，事件使用事件名。 */
public record ProposalTrigger(String type, String cron, String timezone, String event,
                              java.time.Instant executeAt) {
    /** 周期、事件及立即执行均无单独的触发时刻。 */
    public ProposalTrigger(String type, String cron, String timezone, String event) {
        this(type, cron, timezone, event, null);
    }
}
