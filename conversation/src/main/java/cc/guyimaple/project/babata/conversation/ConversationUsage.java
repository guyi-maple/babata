package cc.guyimaple.project.babata.conversation;

public record ConversationUsage(long completedTurns, long promptTokens, long completionTokens, long totalTokens) {}
