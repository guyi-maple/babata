package cc.guyimaple.project.babata.conversation.web.response;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.Instant;

/** 展示会话标题、绑定版本和创建更新时间。 */
public record Conversation(
        @JsonFormat(shape = JsonFormat.Shape.STRING) Long id,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Long agentConnectorId,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Long agentId,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Long agentVersionId,
        String title, boolean babata,
        Instant createdAt,
        Instant updatedAt) {}
