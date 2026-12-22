package cc.guyimaple.project.babata.domain;

import java.util.Objects;
import java.util.UUID;

public record RunIdentificationRef(UUID ownerId, UUID runId) {
    public RunIdentificationRef {
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(runId, "runId");
    }
}
