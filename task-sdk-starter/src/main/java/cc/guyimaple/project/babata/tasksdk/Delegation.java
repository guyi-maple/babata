package cc.guyimaple.project.babata.tasksdk;

/** 会话服务提交的已核验来源及模型建议，只允许一次文本委派。 */
public record Delegation(long conversationId, long messageId, String executorRef, String objective, String input) {}
