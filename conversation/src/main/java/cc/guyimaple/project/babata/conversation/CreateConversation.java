package cc.guyimaple.project.babata.conversation;

import java.util.UUID;

public record CreateConversation(UUID agentId, UUID agentVersionId, String title) {}
