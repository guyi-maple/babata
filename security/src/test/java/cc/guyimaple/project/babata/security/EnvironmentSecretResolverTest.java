package cc.guyimaple.project.babata.security;

import cc.guyimaple.project.babata.domain.SecretRef;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 验证环境凭据的账户隔离及缺失凭据的处理。 */
class EnvironmentSecretResolverTest {
    @Test
    void restrictsLookupsToTheCurrentOwnersNamespace() {
        var owner = UUID.fromString("11111111-2222-3333-4444-555555555555");
        var env = Map.of("BABATA_SECRET_11111111222233334444555555555555_CHAT", "example", "PATH", "private");
        var resolver = new EnvironmentSecretResolver(() -> owner, env::get);
        var ref = new SecretRef("CHAT");
        assertEquals("example", resolver.resolve(ref));
        assertThrows(IllegalStateException.class, () -> resolver.resolve(new SecretRef("PATH")));
        assertThrows(IllegalStateException.class, () -> new EnvironmentSecretResolver(UUID::randomUUID, env::get).resolve(ref));
        assertThrows(IllegalArgumentException.class, () -> new SecretRef("../CHAT"));
    }
}
