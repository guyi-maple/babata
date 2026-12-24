package cc.guyimaple.project.babata.domain.task;

/** 记录用户要求的触发方式。定时使用六字段表达式和时区，事件使用事件名。 */
public record ProposalTrigger(String type, String cron, String timezone, String event) {}
