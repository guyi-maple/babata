package cc.guyimaple.project.babata.conversation;

import cc.guyimaple.project.babata.domain.TokenUsage;

import java.time.Instant;
import java.util.UUID;

/** 展示消息正文、所属轮次状态和助手用量。 */
public record ConversationMessage(UUID id, UUID runId, long sequence, String role, String body,
                                  String status, TokenUsage usage, Instant createdAt) {}
