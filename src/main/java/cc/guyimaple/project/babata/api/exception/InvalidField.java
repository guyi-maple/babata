package cc.guyimaple.project.babata.api.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 标识校验失败的字段路径，避免在响应中回显输入值。 */
@Getter
@RequiredArgsConstructor
public final class InvalidField extends IllegalArgumentException {
    private final String path;
}
