package cc.guyimaple.project.babata.delegation.domain.dto;

/** 会话端只提交触发意图，由任务服务校验时区、事件和执行策略。 */
public record Schedule(String type, String cron, String timezone, String event, java.time.Instant executeAt) {}
