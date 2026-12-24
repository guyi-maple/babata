package cc.guyimaple.project.babata.delegation.domain.dto;

/** 任务管理意图，查询直接返回，变更需要另行确认。 */
public record Management(long conversationId, long messageId, String task, String operation,
                         String cron, String timezone, String runId, java.util.Map<String,Object> patch, String cursorMode) {}
