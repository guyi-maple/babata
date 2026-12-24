package cc.guyimaple.project.babata.capability.resource.driver;

import cc.guyimaple.project.babata.capability.resource.ResourceFailure;
import cc.guyimaple.project.babata.domain.SecretResolver;
import org.junit.jupiter.api.Test;
import java.net.URI;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

/** 在无外部网络的环境下验证不同执行位置的解析权限和凭据隔离。 */
class DirectPolicyTest {
    /** 重复协议键必须在装配时失败。 */
    @Test
    void duplicateKey() {
        assertThrows(IllegalStateException.class, () -> new DriverRegistry(List.of(new HttpJsonDriver(), new HttpJsonDriver())));
    }

    /** 只在完全匹配目标且使用 TLS 时读取对应账户的凭据版本。 */
    @Test
    void isolatedResolvers() {
        var reads = new AtomicInteger();
        SecretResolver secrets = ref -> {
            reads.incrementAndGet();
            return "fixture";
        };
        var uri = URI.create("https://orders.invalid:8443/mcp");
        var first = new DirectResolver(secrets, new DirectPolicy("first", "mcp|" + uri + "|192.0.2.1|ORDERS_V1"));
        var second = new DirectResolver(secrets, new DirectPolicy("second", "mcp|" + uri + "|192.0.2.2|ORDERS_V2"));
        assertThrows(ResourceFailure.class, () -> first.resolve("mcp", uri, "ORDERS_V2", 100));
        assertThrows(ResourceFailure.class, () -> second.resolve("mcp", uri, "ORDERS_V1", 100));
        assertThrows(ResourceFailure.class, () -> first.resolve("http", uri, "ORDERS_V1", 100));
        assertThrows(ResourceFailure.class, () -> first.resolve("mcp", uri.resolve("/other"), "ORDERS_V1", 100));
        var unsafe = new DirectResolver(secrets, new DirectPolicy("third", "mcp|http://example.invalid/a|192.0.2.1|ORDERS_V1"));
        assertThrows(ResourceFailure.class, () -> unsafe.resolve("mcp", URI.create("http://example.invalid/a"), "ORDERS_V1", 100));
        assertEquals(0, reads.get());
        try (var a = first.resolve("mcp", uri, "ORDERS_V1", 1000);
             var b = second.resolve("mcp", uri, "ORDERS_V2", 1000)) {
            assertNotSame(a, b);
            // 初始化完成后如果授权失效，不再发出工具调用。
            var error = assertThrows(ResourceFailure.class,
                    () -> a.run(() -> false, () -> a.exchange("POST", new byte[0], null, null)));
            assertEquals("STALE_BINDING", error.getMessage());
        }
        assertEquals(2, reads.get());
    }
}
