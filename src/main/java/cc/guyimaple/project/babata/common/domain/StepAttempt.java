package cc.guyimaple.project.babata.common.domain;

import java.time.Instant;

/** 唯一标识一次执行尝试，重试时保留业务幂等键。 */
public record StepAttempt(long ownerId, long runId, long stepId, int attemptNo, long fenceToken,
                          String workerId, String executorRef, String inputRef, String idempotencyKey, Instant deadline) {}
