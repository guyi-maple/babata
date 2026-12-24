package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.security.auth.TaskAuthentication;
import cc.guyimaple.project.babata.model.connector.ModelConnector;
import cc.guyimaple.project.babata.task.service.ExecutionJournal;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.web.client.RestClientResponseException;
import com.openai.errors.OpenAIServiceException;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** 对每个模型轮次记录真实用量，包括工具返回后的后续模型调用。 */
@RequiredArgsConstructor
final class UsageChatModel implements ModelConnector {
    private final ModelConnector delegate;
    private final TaskAuthentication identity;
    private final ExecutionJournal journal;
    private final AtomicInteger sequence = new AtomicInteger();

    /** 沿用模型配置，仅在用户指定时限制单轮输出。 */
    @Override
    public ChatOptions getOptions() {
        return delegate.getOptions();
    }

    private int beginCall() {
        int call = sequence.incrementAndGet();
        if (!journal.beginCall(identity.attempt(), call)) {
            identity.failed("INACTIVE_ATTEMPT");
            throw new IllegalStateException("Inactive model call");
        }
        return call;
    }

    /** 同步响应返回后按上游报告的用量结算。 */
    @Override
    public ChatResponse call(Prompt prompt) {
        int call = beginCall();
        try {
            var response = delegate.call(prompt);
            settle(call, response);
            return response;
        } catch (RuntimeException failure) {
            classify(failure);
            throw failure;
        }
    }

    /** 实际订阅才登记调用，流式累计用量只取最后一次有效报告。 */
    @Override
    public Flux<ChatResponse> stream(Prompt prompt) {
        return Flux.defer(() -> {
            int call = beginCall();
            var latest = new AtomicReference<ChatResponse>();
            return Flux.defer(() -> delegate.stream(prompt)).doOnNext(response -> {
                if (total(response) > 0) latest.set(response);
            }).doOnComplete(() -> settle(call, latest.get())).doOnError(this::classify);
        });
    }

    private long total(ChatResponse response) {
        if (response == null || response.getMetadata().getUsage() == null) return 0;
        var total = response.getMetadata().getUsage().getTotalTokens();
        return total == null ? 0 : total;
    }

    private void settle(int call, ChatResponse response) {
        long tokens = total(response);
        if (tokens > 0) journal.settle(identity.attempt(), call, tokens);
    }

    private void classify(Throwable failure) {
        // 业务拒绝和认证错误不进入重试队列。
        for (var cause = failure; cause != null; cause = cause.getCause()) {
            int status = switch (cause) {
                case OpenAIServiceException http -> http.statusCode();
                case RestClientResponseException http -> http.getStatusCode().value();
                default -> 0;
            };
            if (status == 429) identity.failed("THROTTLED");
            else if (status == 408 || cause instanceof TimeoutException || cause instanceof java.net.SocketTimeoutException)
                identity.failed("TIMEOUT");
            else if (status >= 500 || cause instanceof IOException) identity.failed("NETWORK");
            else if (status >= 400) identity.failed("REQUEST_REJECTED");
            else continue;
            return;
        }
    }
}
