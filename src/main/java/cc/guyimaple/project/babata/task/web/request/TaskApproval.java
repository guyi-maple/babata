package cc.guyimaple.project.babata.task.web.request;

import java.time.Instant;
import java.util.Map;

/** 用户确认的偏好与一项精确授权。 */
public record TaskApproval(Map<String,String> preferences, String operation, String target, String payload,
                           Instant expiresAt, String namespace) {}
