package cc.guyimaple.project.babata.capability.driver.resource;

import cc.guyimaple.project.babata.security.domain.SecretRef;
import cc.guyimaple.project.babata.security.domain.SecretResolver;
import cc.guyimaple.project.babata.capability.exception.resource.ResourceFailure;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import java.net.*;
import java.util.*;

/** 仅允许部署方明确列出的协议、完整地址、固定 IP 与凭据版本组合。 */
@Component
@RequiredArgsConstructor
@EnableConfigurationProperties(DirectPolicy.class)
public class DirectResolver {
    private final SecretResolver secrets;

    private final DirectPolicy policy;

    /** 在可信账户上下文中解析凭据；固定连接 IP，保留原域名进行 TLS 校验。 */
    public DirectConnection resolve(String driver, URI uri, String alias, int timeoutMs) {
        for (String item : policy.allowedTargets().split(",")) {
            var rule = item.strip().split("\\|", -1);
            if (rule.length != 4 || !driver.equals(rule[0]) || !uri.toASCIIString().equals(rule[1])
                    || !Objects.toString(alias, "").equals(rule[3])) continue;
            try {
                // 只使用部署方指定的数字地址，避免校验后再次解析 DNS。
                if (!rule[2].matches("[0-9.]+|[0-9a-fA-F:]*:[0-9a-fA-F:]+")) break;
                var address = InetAddress.getByName(rule[2]);
                if (address.isAnyLocalAddress() || address.isMulticastAddress() || address.isLinkLocalAddress()) break;
                String host = uri.getHost();
                if ((host.matches("[0-9.]+") || host.startsWith("[")) && !InetAddress.getByName(host).equals(address)) break;
                if (address.isLoopbackAddress() && !uri.getHost().equals("127.0.0.1") && !uri.getHost().equals("[::1]")) break;
                if (alias != null && !"https".equals(uri.getScheme())) break;
                return new DirectConnection(uri, address, alias == null ? null : bearer(alias), timeoutMs);
            } catch (UnknownHostException invalid) {
                break;
            }
        }
        throw new ResourceFailure("ACCESS_DENIED");
    }

    private String bearer(String alias) {
        try {
            String secret = secrets.resolve(new SecretRef(alias));
            if (secret.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException();
            return "Bearer " + secret;
        } catch (IllegalArgumentException | IllegalStateException unavailable) {
            throw new ResourceFailure("AUTH_FAILED");
        }
    }
}
