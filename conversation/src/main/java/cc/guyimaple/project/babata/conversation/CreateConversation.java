package cc.guyimaple.project.babata.conversation;

import java.util.UUID;

/** 指定新会话的智能体、可选版本和标题。 */
public record CreateConversation(UUID agentId, UUID agentVersionId, String title) {}
