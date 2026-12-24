package cc.guyimaple.project.babata.dto.delegation;

/** 会话端只提交触发意图，由任务服务校验时区、事件和执行策略。 */
public record Schedule(String type, String cron, String timezone, String event) {}
