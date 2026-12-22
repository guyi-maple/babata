package cc.guyimaple.project.api.controller;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.util.UUID;

/** 携带可选运行标识以报告上游服务失败。 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class UpstreamFailure extends RuntimeException {
    final UUID runId;
}
