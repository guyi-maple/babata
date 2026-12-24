package cc.guyimaple.project.babata.common.domain;

import java.util.Objects;
import java.util.UUID;

/** 用账户和运行标识共同定位一次执行。 */
public record RunIdentificationRef(Long ownerId, UUID runId) {
    public RunIdentificationRef {
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(runId, "runId");
    }
}
