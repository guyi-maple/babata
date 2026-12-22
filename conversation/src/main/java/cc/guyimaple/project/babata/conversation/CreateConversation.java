package cc.guyimaple.project.babata.conversation;

/** 指定新会话的智能体、可选版本和标题。 */
public record CreateConversation(Long agentId, Long agentVersionId, String title) {}
