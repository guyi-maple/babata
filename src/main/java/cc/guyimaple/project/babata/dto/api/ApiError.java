package cc.guyimaple.project.babata.dto.api;

import java.util.Map;

/** 封装统一错误响应中的状态、请求标识和公开详情。 */
public record ApiError(String code, String message, String requestId, Map<String, Object> details) {}
