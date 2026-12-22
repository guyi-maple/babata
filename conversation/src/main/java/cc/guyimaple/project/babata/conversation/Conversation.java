package cc.guyimaple.project.babata.conversation;

import java.time.Instant;
import java.util.UUID;

/** 展示会话标题、绑定版本和创建更新时间。 */
public record Conversation(UUID id, UUID agentId, UUID agentVersionId, String title,
                           Instant createdAt, Instant updatedAt) {}
