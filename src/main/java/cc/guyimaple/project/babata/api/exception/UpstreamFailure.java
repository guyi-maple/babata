package cc.guyimaple.project.babata.api.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.UUID;

/** 携带可选运行标识以报告上游服务失败。 */
@Getter
@RequiredArgsConstructor
public final class UpstreamFailure extends RuntimeException {
    private final UUID runId;
}
