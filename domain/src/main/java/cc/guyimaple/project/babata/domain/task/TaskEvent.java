package cc.guyimaple.project.babata.domain.task;

import java.time.Instant;
import java.util.UUID;

/** 跨模块事件信封，事件标识用于去重，关联键用于匹配账户内的等待订阅。 */
public record TaskEvent(UUID eventId, String type, long ownerId, long taskId, long runId,
                        String correlationId, Instant occurredAt, String source, String dataRef) {}
