package cc.guyimaple.project.babata.tasksdk;

/** 会话服务提交的已核验来源及模型建议，可指定顺序执行的文本助手及触发策略。 */
public record Delegation(long conversationId, long messageId, String executorRef, String objective, String input,
                         java.util.List<String> steps, Schedule trigger,
                         Integer tokenBudget, String misfire, String reentry, java.util.Map<String,Object> requirements) {
    /** 兼容未附带结构化要求的触发提案。 */
    public Delegation(long conversationId, long messageId, String executorRef, String objective, String input,
                      java.util.List<String> steps, Schedule trigger, Integer tokenBudget, String misfire, String reentry) {
        this(conversationId, messageId, executorRef, objective, input, steps, trigger, tokenBudget, misfire, reentry, null);
    }

    /** 兼容旧客户端的一次性文本委派。 */
    public Delegation(long conversationId, long messageId, String executorRef, String objective, String input) {
        this(conversationId, messageId, executorRef, objective, input, null, null, null, null, null);
    }
}
