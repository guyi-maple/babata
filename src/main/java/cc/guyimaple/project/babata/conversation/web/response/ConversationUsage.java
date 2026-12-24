package cc.guyimaple.project.babata.conversation.web.response;

/** 汇总会话成功轮数及提示、回复和总令牌用量。 */
public record ConversationUsage(long completedTurns, long promptTokens, long completionTokens, long totalTokens) {}
