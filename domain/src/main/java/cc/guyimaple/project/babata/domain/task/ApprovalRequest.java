package cc.guyimaple.project.babata.domain.task;

import java.time.Instant;

/** 将审批绑定到具体调用、目标及规范化参数，决策时须重新验证权限。 */
public record ApprovalRequest(long approvalId, long ownerId, long runId, long invocationId,
                              String resource, String payloadHash, String risk, Instant expiresAt) {}
