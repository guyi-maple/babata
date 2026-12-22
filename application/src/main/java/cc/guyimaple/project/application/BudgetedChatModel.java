package cc.guyimaple.project.application;

import cc.guyimaple.project.babata.security.TaskAuthentication;
import cc.guyimaple.project.babata.task.service.ExecutionJournal;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.web.client.RestClientResponseException;
import com.openai.errors.OpenAIServiceException;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** 对每个模型轮次独立预留和结算，包括工具返回后的后续模型调用。 */
@RequiredArgsConstructor
final class BudgetedChatModel implements ChatModel {
    private final ChatModel delegate;
    private final TaskAuthentication identity;
    private final ExecutionJournal journal;
    private final AtomicInteger sequence = new AtomicInteger();

    /** 为未指定输出上限的持久任务设置默认生成上限。 */
    @Override
    public ChatOptions getOptions() {
        var options = delegate.getOptions();
        return options.getMaxTokens() == null ? options.mutate().maxTokens(4096).build() : options;
    }

    private int reserve(Prompt prompt) {
        int call = sequence.incrementAndGet();
        // 采用消息的 UTF-8 长度预估输入，加上输出上限，模型报告实际用量后释放差额。
        long amount = getOptions().getMaxTokens();
        for (var message : prompt.getInstructions()) {
            amount += 16L + message.toString().getBytes(StandardCharsets.UTF_8).length;
        }
        if (!journal.reserve(identity.attempt(), call, amount)) {
            identity.failed("BUDGET_EXHAUSTED");
            throw new IllegalStateException("Budget unavailable");
        }
        return call;
    }

    /** 同步响应返回后按上游报告的用量结算。 */
    @Override
    public ChatResponse call(Prompt prompt) {
        int call = reserve(prompt);
        try {
            var response = delegate.call(prompt);
            settle(call, response);
            return response;
        } catch (RuntimeException failure) {
            classify(failure);
            throw failure;
        }
    }

    /** 实际订阅才占用预算，流式累计用量只取最后一次有效报告。 */
    @Override
    public Flux<ChatResponse> stream(Prompt prompt) {
        return Flux.defer(() -> {
            int call = reserve(prompt);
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
        // 未确认是否计费时保留预留；业务拒绝和认证错误不进入重试队列。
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
