package cc.guyimaple.project.babata.tasksdk;

/** 任务管理意图，查询直接返回，变更需要另行确认。 */
public record Management(long conversationId, long messageId, String task, String operation,
                         String cron, String timezone, String runId, java.util.Map<String,Object> patch, String cursorMode) {
    /** 旧调用方仅提交生命周期操作或改期。 */
    public Management(long conversationId, long messageId, String task, String operation,
                      String cron, String timezone, String runId) {
        this(conversationId, messageId, task, operation, cron, timezone, runId, null, null);
    }
}
