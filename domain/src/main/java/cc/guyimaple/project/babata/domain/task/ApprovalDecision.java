package cc.guyimaple.project.babata.domain.task;

import java.time.Instant;

/** 记录审批人对原始参数的单次决定。 */
public record ApprovalDecision(long approvalId, long actorId, String payloadHash, boolean approved, Instant decidedAt) {}
