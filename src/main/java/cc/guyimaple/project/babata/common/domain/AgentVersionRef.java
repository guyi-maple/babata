package cc.guyimaple.project.babata.common.domain;

import java.util.Objects;

/** 组合账户、智能体和版本标识以限定版本归属。 */
public record AgentVersionRef(Long ownerId, Long agentId, Long versionId) {
    public AgentVersionRef {
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(agentId, "agentId");
        Objects.requireNonNull(versionId, "versionId");
    }
}
