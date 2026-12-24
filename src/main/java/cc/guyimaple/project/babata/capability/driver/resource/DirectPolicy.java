package cc.guyimaple.project.babata.capability.driver.resource;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** 来自部署环境的执行位置与可达目标，未显式配置时拒绝所有网络访问。 */
@ConfigurationProperties("babata.resources")
public record DirectPolicy(String executorId, String allowedTargets) {
    /** 提供默认的服务端标识，并拒绝空标识造成的健康状态混用。 */
    public DirectPolicy {
        if (executorId == null) executorId = "Server";
        if (executorId.isBlank()) throw new IllegalArgumentException("executor-id");
        if (allowedTargets == null) allowedTargets = "";
    }
}
