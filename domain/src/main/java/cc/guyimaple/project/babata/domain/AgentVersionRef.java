package cc.guyimaple.project.babata.domain;

import java.util.Objects;
import java.util.UUID;

/** 组合账户、智能体和版本标识以限定版本归属。 */
public record AgentVersionRef(UUID ownerId, UUID agentId, UUID versionId) {
    public AgentVersionRef {
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(agentId, "agentId");
        Objects.requireNonNull(versionId, "versionId");
    }
}
