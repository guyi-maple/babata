package cc.guyimaple.project.api.service.impl;

import cc.guyimaple.project.agent.registry.AgentTestFailure;
import cc.guyimaple.project.agent.registry.AgentTestInput;
import cc.guyimaple.project.api.service.ExecutionKeys;
import cc.guyimaple.project.babata.domain.RunEvent;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import tools.jackson.databind.ObjectMapper;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** 缓存短期调试请求的结果，持久化调用由各业务服务处理。 */
@Component
final class ExecutionKeysImpl implements ExecutionKeys {
    private final OwnerContext owners;
    private final ObjectMapper json;
    private final Cache<ExecutionKey, ExecutionEntry> requests = Caffeine.newBuilder()
            .maximumSize(1024).expireAfterWrite(Duration.ofMinutes(10)).build();

    public ExecutionKeysImpl(OwnerContext owners, ObjectMapper json) {
        this.owners = owners;
        this.json = json;
    }

    private ExecutionKey key(String operation, UUID resource, String value) {
        if (value.isBlank() || value.length() > 128) throw new IllegalArgumentException("Invalid Idempotency-Key");
        return new ExecutionKey(owners.currentId(), operation, resource, value);
    }

    private ExecutionEntry claim(ExecutionKey key, Object input) {
        byte[] fingerprint;
        try {
            fingerprint = MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(input));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
        var entry = new ExecutionEntry(fingerprint, new CompletableFuture<>());
        // 原子占位决定执行权。同键输入不一致或首个请求未完成时拒绝重放。
        var previous = requests.asMap().putIfAbsent(key, entry);
        if (previous == null) return entry;
        if (!Arrays.equals(previous.fingerprint(), fingerprint) || !previous.result().isDone()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        if (previous.result().isCompletedExceptionally()) throw new AgentTestFailure();
        return previous;
    }

    /** 原子占用幂等键，完成后缓存结果并清理被拒绝的请求。 */
    @Override
    public <T> T execute(String operation, UUID resource, String value, Object input, Class<T> type, Supplier<T> action) {
        if (value == null) return action.get();
        var key = key(operation, resource, value);
        var entry = claim(key, input);
        if (entry.result().isDone()) return type.cast(entry.result().join());
        try {
            T result = action.get();
            entry.result().complete(result);
            return result;
        } catch (AgentTestFailure failure) {
            entry.result().completeExceptionally(new AgentTestFailure());
            throw failure;
        } catch (RuntimeException rejected) {
            requests.asMap().remove(key, entry);
            throw rejected;
        }
    }

    /** 首次请求转发事件并记录终态，同键重试仅返回终态。 */
    @Override
    public Flux<RunEvent> stream(UUID resource, String value, AgentTestInput input, Supplier<Flux<RunEvent>> action) {
        if (value == null) return action.get();
        var key = key("agent-stream", resource, value);
        var entry = claim(key, input);
        if (entry.result().isDone()) return Flux.just((RunEvent) entry.result().join());
        try {
            return action.get().doOnNext(event -> {
                switch (event.type()) {
                    case "run.completed", "run.failed", "run.cancelled" -> entry.result().complete(event);
                    default -> { }
                }
            }).doFinally(signal -> {
                if (!entry.result().isDone()) entry.result().completeExceptionally(new AgentTestFailure());
            });
        } catch (RuntimeException rejected) {
            requests.asMap().remove(key, entry);
            throw rejected;
        }
    }
}
