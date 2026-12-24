package cc.guyimaple.project.babata.capability.driver.resource;

import cc.guyimaple.project.babata.capability.exception.resource.ResourceFailure;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.impl.InMemoryDnsResolver;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.io.CloseMode;
import org.apache.hc.core5.util.Timeout;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import java.util.function.BooleanSupplier;

/** 一次探测或调用独占一个连接池，所有协议往返共享总时限。 */
public final class DirectConnection implements AutoCloseable {
    private static final int MAX_BYTES = 1_048_576;
    private final URI target;
    private final String authorization;
    private final CloseableHttpClient client;
    private final int timeoutMs;
    private BooleanSupplier active;

    DirectConnection(URI uri, InetAddress address, String authorization, int timeoutMs) {
        this.target = uri;
        this.authorization = authorization;
        this.timeoutMs = timeoutMs;
        var dns = new InMemoryDnsResolver();
        dns.add(uri.getHost(), address);
        var timeout = Timeout.ofMilliseconds(timeoutMs);
        var pool = PoolingHttpClientConnectionManagerBuilder.create().setDnsResolver(dns)
                .setDefaultConnectionConfig(ConnectionConfig.custom().setConnectTimeout(timeout)
                        .setSocketTimeout(timeout).build()).build();
        client = HttpClients.custom().setConnectionManager(pool).disableRedirectHandling()
                .disableAutomaticRetries().disableCookieManagement().disableContentCompression().build();
    }

    /** 对整个会话限时，取消和超时均关闭底层连接，不自动重放请求。 */
    public <T> T run(BooleanSupplier active, Supplier<T> action) {
        this.active = active;
        var task = new FutureTask<>(action::get);
        Thread.startVirtualThread(task);
        try {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
            // 长时间等待期间也要观察跨实例撤权和取消。退出后立即关闭独占连接。
            while (true) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) throw new ResourceFailure("TIMEOUT");
                try {
                    return task.get(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(500)), TimeUnit.NANOSECONDS);
                } catch (TimeoutException tick) {
                    if (System.nanoTime() >= deadline) throw new ResourceFailure("TIMEOUT");
                    if (!active.getAsBoolean()) throw new ResourceFailure("STALE_BINDING");
                }
            }
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            throw new ResourceFailure("CANCELLED");
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof ResourceFailure error) throw error;
            throw new ResourceFailure("PROTOCOL_ERROR");
        } finally {
            task.cancel(true);
            close();
        }
    }

    /** 断开当前会话，阻止凭据或地址变化后复用旧连接。 */
    @Override
    public void close() {
        client.close(CloseMode.IMMEDIATE);
    }

    DirectReply exchange(String method, byte[] body, String session, String version) {
        // MCP 枚举与真正调用之间可能发生撤权。清理已有会话仍允许 DELETE。
        if (!"DELETE".equals(method) && !active.getAsBoolean()) throw new ResourceFailure("STALE_BINDING");
        var request = new HttpUriRequestBase(method, target);
        request.setHeader("Accept", body == null ? "application/json" : "application/json, text/event-stream");
        if (authorization != null) request.setHeader("Authorization", authorization);
        if (session != null) request.setHeader("Mcp-Session-Id", session);
        if (version != null) request.setHeader("MCP-Protocol-Version", version);
        if (body != null) request.setEntity(new ByteArrayEntity(body, ContentType.APPLICATION_JSON));
        try {
            return client.execute(request, response -> {
                int code = response.getCode();
                if (code == 401 || code == 403) throw new ResourceFailure("AUTH_FAILED");
                if (code >= 300 && code < 400) throw new ResourceFailure("REDIRECT_DENIED");
                if (code < 200 || code >= 300) throw new ResourceFailure("UPSTREAM_ERROR");
                var header = response.getFirstHeader("Mcp-Session-Id");
                var entity = response.getEntity();
                if (entity == null) return new DirectReply(null, "", "");
                String type = Objects.toString(entity.getContentType(), "").split(";", 2)[0].strip();
                var bytes = entity.getContent().readNBytes(MAX_BYTES + 1);
                if (bytes.length > MAX_BYTES) {
                    request.cancel();
                    throw new ResourceFailure("RESULT_TOO_LARGE");
                }
                return new DirectReply(header == null ? null : header.getValue(), type,
                        new String(bytes, StandardCharsets.UTF_8));
            });
        } catch (SocketTimeoutException timeout) {
            throw new ResourceFailure("TIMEOUT");
        } catch (IOException unavailable) {
            throw new ResourceFailure("UNREACHABLE");
        }
    }
}
