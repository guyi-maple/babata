package cc.guyimaple.project.babata.delegation.domain.dto;

/** 会话服务提交的已核验来源及模型建议，可指定顺序执行的文本助手及触发策略。 */
public record Delegation(long conversationId, long messageId, String executorRef, String objective, String input,
                         java.util.List<String> steps, Schedule trigger,
                         Integer tokenBudget, String misfire, String reentry, java.util.Map<String,Object> requirements) {
    /** 构造没有触发策略和附加要求的单次委派。 */
    public static Delegation once(long conversationId, long messageId, String ref, String objective, String input) {
        return new Delegation(conversationId, messageId, ref, objective, input, null, null, null, null, null, null);
    }
}
