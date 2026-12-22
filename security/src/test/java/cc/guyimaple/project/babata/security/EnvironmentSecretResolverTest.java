package cc.guyimaple.project.babata.security;

import cc.guyimaple.project.babata.domain.SecretRef;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 验证环境凭据的账户隔离及缺失凭据的处理。 */
class EnvironmentSecretResolverTest {
    @Test
    void restrictsLookupsToTheCurrentOwnersNamespace() {
        var owner = 123L;
        var env = Map.of("BABATA_SECRET_123_CHAT", "example", "PATH", "private");
        var resolver = new EnvironmentSecretResolver(() -> owner, env::get);
        var ref = new SecretRef("CHAT");
        assertEquals("example", resolver.resolve(ref));
        assertThrows(IllegalStateException.class, () -> resolver.resolve(new SecretRef("PATH")));
        assertThrows(IllegalStateException.class, () -> new EnvironmentSecretResolver(() -> 456L, env::get).resolve(ref));
        assertThrows(IllegalArgumentException.class, () -> new SecretRef("../CHAT"));
    }
}
