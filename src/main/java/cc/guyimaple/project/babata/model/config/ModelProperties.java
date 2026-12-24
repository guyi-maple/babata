package cc.guyimaple.project.babata.model.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.Set;

/** 模型凭据加密密钥与允许连接的服务地址。 */
@Component
@ConfigurationProperties("babata.models")
@Getter
@Setter
public class ModelProperties {
    private String encryptionKey = "";
    private Set<String> allowedBaseUrls;
}
