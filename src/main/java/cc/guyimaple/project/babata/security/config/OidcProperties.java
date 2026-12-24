package cc.guyimaple.project.babata.security.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 访问令牌的签发方、密钥集地址和目标受众。 */
@Component
@ConfigurationProperties("babata.oidc")
@Getter
@Setter
public class OidcProperties {
    private String issuer;
    private String jwks;
    private String audience;
}
