package cc.guyimaple.project.babata.security.config;

import cc.guyimaple.project.babata.security.domain.SecretRef;
import cc.guyimaple.project.babata.security.domain.SecretResolver;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.util.function.Function;
import java.util.function.Supplier;

/** 从按账户隔离的环境变量中解析模型凭据。 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class EnvironmentSecretResolver implements SecretResolver {
    private final Supplier<Long> owner;
    private final Function<String, String> lookup;

    /** 将账户标识规范化后拼接别名并拒绝空凭据。 */
    @Override
    public String resolve(SecretRef reference) {
        Long account = owner.get();
        String secret = lookup.apply("BABATA_SECRET_" + account + "_" + reference.alias());
        if (secret == null || secret.isBlank()) throw new IllegalStateException("Secret unavailable");
        return secret;
    }
}
