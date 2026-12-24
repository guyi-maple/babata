package cc.guyimaple.project.babata.domain.task;

import java.time.Instant;
import java.util.Map;

/** 用户确认的偏好与一项精确授权，额度为整个授权期总次数。 */
public record TaskApproval(Map<String,String> preferences, String operation, String target, String payload,
                           int quota, Instant expiresAt, String namespace) {}
