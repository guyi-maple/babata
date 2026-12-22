package cc.guyimaple.project.babata.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record RunContext(UUID ownerId, UUID taskId, UUID runId, UUID stepId,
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

    public void requireOwner(AgentVersionRef version) {
        if (!ownerId.equals(version.ownerId())) {
            throw new SecurityException("Agent version belongs to another owner");
        }
    }

    public void requireRun(RunIdentificationRef run) {
        if (!ownerId.equals(run.ownerId()) || !runId.equals(run.runId())) {
            throw new SecurityException("Run does not match execution context");
        }
    }
}
