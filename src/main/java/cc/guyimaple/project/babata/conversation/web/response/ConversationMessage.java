package cc.guyimaple.project.babata.conversation.web.response;

import cc.guyimaple.project.babata.common.domain.TokenUsage;
import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.Instant;
import java.util.UUID;

/** 展示消息正文、所属轮次状态和助手用量。 */
public record ConversationMessage(
        @JsonFormat(shape = JsonFormat.Shape.STRING) Long id,
        UUID runId,
        long sequence,
        String role,
        String body,
        String status, String proposalId,
        TokenUsage usage,
        Instant createdAt, tools.jackson.databind.JsonNode approval) {}
