package cc.guyimaple.project.babata.conversation;

import cc.guyimaple.project.babata.domain.TokenUsage;
import java.time.Instant;
import java.util.UUID;

public record ConversationMessage(UUID id, UUID runId, long sequence, String role, String body,
                                  String status, TokenUsage usage, Instant createdAt) {}
