package cc.guyimaple.project.application;

import org.springframework.boot.test.context.TestConfiguration;

import java.util.Base64;

/** 让同一测试进程的多个应用实例共享临时加密主密钥。 */
@TestConfiguration(proxyBeanMethods = false)
@org.springframework.context.annotation.Import({CompatibilityFixture.class,LocalApprovalFixture.class,TransformFixture.class})
public class ConversationTestConfiguration {
    static final String KEY = Base64.getEncoder().encodeToString(new java.security.SecureRandom().generateSeed(32));
}
