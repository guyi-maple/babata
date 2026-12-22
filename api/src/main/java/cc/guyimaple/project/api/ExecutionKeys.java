package cc.guyimaple.project.api;

import cc.guyimaple.project.agent.registry.AgentTestInput;
import cc.guyimaple.project.agent.registry.AgentTestFailure;
import cc.guyimaple.project.babata.domain.RunEvent;
import cc.guyimaple.project.babata.security.OwnerContext;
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

/** Process-local replay for short-lived debug operations. Durable messages and tools use their own stores. */
@Component
final class ExecutionKeys {
    private final OwnerContext owners;
    private final ObjectMapper json;
    private final Cache<ExecutionKey, ExecutionEntry> requests = Caffeine.newBuilder()
            .maximumSize(1024).expireAfterWrite(Duration.ofMinutes(10)).build();

    ExecutionKeys(OwnerContext owners, ObjectMapper json) {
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
        var previous = requests.asMap().putIfAbsent(key, entry);
        if (previous == null) return entry;
        if (!Arrays.equals(previous.fingerprint(), fingerprint) || !previous.result().isDone()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        if (previous.result().isCompletedExceptionally()) throw new AgentTestFailure();
        return previous;
    }

    <T> T execute(String operation, UUID resource, String value, Object input, Class<T> type, Supplier<T> action) {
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

    Flux<RunEvent> stream(UUID resource, String value, AgentTestInput input, Supplier<Flux<RunEvent>> action) {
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
