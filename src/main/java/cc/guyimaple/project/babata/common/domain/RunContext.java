package cc.guyimaple.project.babata.common.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** 汇集一次运行的身份、追踪、策略和截止时间约束。 */
public record RunContext(Long ownerId, UUID taskId, UUID runId, UUID stepId,
                         String policySnapshotId, String traceId, Instant deadline, String idempotencyKey) {
    public RunContext {
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(taskId, "taskId");
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(stepId, "stepId");
        Objects.requireNonNull(policySnapshotId, "policySnapshotId");
        Objects.requireNonNull(traceId, "traceId");
        Objects.requireNonNull(deadline, "deadline");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
    }

    /** 比较版本所属账户与执行账户，拒绝跨账户引用。 */
    public void requireOwner(AgentVersionRef version) {
        if (!ownerId.equals(version.ownerId())) {
            throw new SecurityException("Agent version belongs to another owner");
        }
    }

    /** 同时核对账户和运行标识，防止操作其他任务。 */
    public void requireRun(RunIdentificationRef run) {
        if (!ownerId.equals(run.ownerId()) || !runId.equals(run.runId())) {
            throw new SecurityException("Run does not match execution context");
        }
    }
}
