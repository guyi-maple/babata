package cc.guyimaple.project.babata.conversation.web.request;

/** 指定新会话的连接器和标题。 */
public record CreateConversation(Long agentConnectorId, String title) {}
