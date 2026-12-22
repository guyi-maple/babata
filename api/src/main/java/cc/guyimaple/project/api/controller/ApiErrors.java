package cc.guyimaple.project.api.controller;

import cc.guyimaple.project.agent.registry.AgentConflict;
import cc.guyimaple.project.agent.registry.AgentTestFailure;
import cc.guyimaple.project.babata.capability.IdempotencyConflict;
import cc.guyimaple.project.babata.conversation.ConversationConflict;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.TypeMismatchException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.Map;
import java.util.NoSuchElementException;

/** 将认证失败和业务异常转换为统一的 HTTP 错误响应。 */
@RestControllerAdvice
@RequiredArgsConstructor
public final class ApiErrors implements AuthenticationEntryPoint, AccessDeniedHandler {
    private static final System.Logger LOG = System.getLogger(ApiErrors.class.getName());
    private final ObjectMapper json;

    /** 设置 Bearer 认证提示并返回未认证状态。 */
    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException failure)
            throws IOException {
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        write(request, response, HttpStatus.UNAUTHORIZED, Map.of());
    }

    /** 将授权拒绝转换为禁止访问响应。 */
    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException failure)
            throws IOException {
        write(request, response, HttpStatus.FORBIDDEN, Map.of());
    }

    /** 按异常类别映射状态码并仅返回允许公开的错误字段。 */
    @ExceptionHandler(Exception.class)
    public void handleFailure(HttpServletRequest request, HttpServletResponse response, Exception failure)
            throws IOException {
        if (response.isCommitted()) return;
        HttpStatus status = switch (failure) {
            case AccessDeniedException denied -> HttpStatus.FORBIDDEN;
            case NoSuchElementException missing -> HttpStatus.NOT_FOUND;
            case cc.guyimaple.project.babata.domain.task.TaskConflict conflict -> HttpStatus.CONFLICT;
            case AgentConflict conflict -> HttpStatus.CONFLICT;
            case ConversationConflict conflict -> HttpStatus.CONFLICT;
            case IdempotencyConflict conflict -> HttpStatus.CONFLICT;
            case org.springframework.dao.OptimisticLockingFailureException conflict -> HttpStatus.CONFLICT;
            case DataIntegrityViolationException duplicate -> HttpStatus.CONFLICT;
            case cc.guyimaple.project.babata.capability.SearchUnavailable unavailable -> HttpStatus.BAD_GATEWAY;
            case AgentTestFailure failed -> HttpStatus.BAD_GATEWAY;
            case UpstreamFailure failed -> HttpStatus.BAD_GATEWAY;
            case TypeMismatchException invalid -> HttpStatus.BAD_REQUEST;
            case HttpMessageNotReadableException invalid -> HttpStatus.BAD_REQUEST;
            case IllegalArgumentException invalid -> HttpStatus.BAD_REQUEST;
            case ErrorResponse error -> {
                error.getHeaders().forEach((name, values) -> values.forEach(value -> response.addHeader(name, value)));
                yield HttpStatus.valueOf(error.getStatusCode().value());
            }
            default -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
        Map<String, Object> details = switch (failure) {
            case MissingRequestHeaderException missing -> Map.of("header", missing.getHeaderName());
            case UpstreamFailure failed when failed.runId != null -> Map.of("runId", failed.runId);
            default -> Map.of();
        };
        if (status == HttpStatus.INTERNAL_SERVER_ERROR) {
            LOG.log(System.Logger.Level.ERROR, "Request {0} failed ({1})",
                    request.getAttribute(RequestIdFilter.HEADER), failure.getClass().getSimpleName());
        }
        write(request, response, status, details);
    }

    private void write(HttpServletRequest request, HttpServletResponse response, HttpStatus status,
                       Map<String, Object> details) throws IOException {
        String requestId = (String) request.getAttribute(RequestIdFilter.HEADER);
        response.setStatus(status.value());
        response.setHeader(RequestIdFilter.HEADER, requestId);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        json.writeValue(response.getOutputStream(), new ApiError(status.name(), status.getReasonPhrase(), requestId, details));
    }
}
