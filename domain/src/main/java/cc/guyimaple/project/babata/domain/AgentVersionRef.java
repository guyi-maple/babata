package cc.guyimaple.project.babata.domain;

import java.util.Objects;
import java.util.UUID;

public record AgentVersionRef(UUID ownerId, UUID agentId, UUID versionId) {
    public AgentVersionRef {
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(agentId, "agentId");
        Objects.requireNonNull(versionId, "versionId");
    }
}
