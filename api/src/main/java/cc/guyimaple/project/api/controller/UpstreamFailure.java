package cc.guyimaple.project.api.controller;

import java.util.UUID;

/** 携带可选运行标识以报告上游服务失败。 */
final class UpstreamFailure extends RuntimeException {
    final UUID runId;

    UpstreamFailure(UUID runId) {
        this.runId = runId;
    }
}
