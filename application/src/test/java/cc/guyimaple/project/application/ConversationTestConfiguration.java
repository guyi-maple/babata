package cc.guyimaple.project.application;

import cc.guyimaple.project.babata.domain.SecretResolver;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** 为会话集成测试提供隔离的模型凭据。 */
@TestConfiguration(proxyBeanMethods = false)
public class ConversationTestConfiguration {
    @Bean
    @Primary
    SecretResolver testModelSecret() {
        return ref -> "test-only-secret";
    }
}
