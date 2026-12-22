package cc.guyimaple.project.api;

import java.util.UUID;

final class UpstreamFailure extends RuntimeException {
    final UUID runId;

    UpstreamFailure(UUID runId) {
        this.runId = runId;
    }
}
