package cc.guyimaple.project.babata.conversation;

import java.time.Instant;
import java.util.UUID;

public record Conversation(UUID id, UUID agentId, UUID agentVersionId, String title,
                           Instant createdAt, Instant updatedAt) {}
