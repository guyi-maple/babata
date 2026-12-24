package cc.guyimaple.project.babata.tasksdk;

import cc.guyimaple.project.babata.tasksdk.service.TaskClient;
import cc.guyimaple.project.babata.tasksdk.service.impl.RemoteTaskClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.client.RestClient;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import java.time.Duration;
import java.net.http.HttpClient;

/** 独立会话进程按需使用指定网关，组合应用优先采用本地实现。 */
@AutoConfiguration
public class TaskSdkConfiguration {
    @Bean
    @ConditionalOnMissingBean(TaskClient.class)
    TaskClient remoteTaskClient(@Value("${babata.task-sdk.url:}") String url,
                                @Value("${babata.task-sdk.secret:}") String secret) {
        // 未配置网关时仍允许原有显式会话，调用委派功能时拒绝发送凭据。
        if (!url.isBlank()) {
            var uri = java.net.URI.create(url);
            var loopback = "http".equals(uri.getScheme()) && java.util.Set.of("localhost", "127.0.0.1", "[::1]")
                    .contains(java.util.Objects.toString(uri.getHost(), ""));
            if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                    || !("https".equals(uri.getScheme()) || loopback)) throw new IllegalArgumentException("Invalid task SDK URL");
        }
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build());
        factory.setReadTimeout(Duration.ofSeconds(10));
        return new RemoteTaskClient(RestClient.builder().baseUrl(url + "/api/v1/delegations")
                .requestFactory(factory).requestInterceptor((req, body, next) -> {
                    var auth = SecurityContextHolder.getContext().getAuthentication();
                    if (secret.isBlank() || url.isBlank() || !(auth instanceof JwtAuthenticationToken token)
                            || !auth.isAuthenticated()) throw new IllegalStateException("Task SDK unavailable");
                    req.getHeaders().setBearerAuth(token.getToken().getTokenValue());
                    req.getHeaders().set("X-Babata-Service", secret);
                    return next.execute(req, body);
                }).build());
    }
}
