package cc.guyimaple.project.babata.connector.model;

import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import reactor.core.publisher.Flux;
import java.time.Duration;
import java.util.function.BooleanSupplier;

/** 适配 OpenAI 兼容服务，每轮推理开始前重新检查实例状态。 */
@RequiredArgsConstructor
public final class OpenAiCompatibleConnector implements ModelConnector {
    private final ChatModel delegate;
    private final BooleanSupplier enabled;

    /** 组装客户端，持久任务的重试交给调度器。 */
    public static ModelConnector connect(String url, String key, String modelKey, Double temperature,
            Integer maxTokens, int timeout, boolean task, BooleanSupplier enabled) {
        var options = OpenAiChatOptions.builder().baseUrl(url).apiKey(key).model(modelKey)
                .timeout(Duration.ofSeconds(timeout));
        if (task) options.maxRetries(0);
        if (temperature != null) options.temperature(temperature);
        if (maxTokens != null) options.maxTokens(maxTokens);
        return new OpenAiCompatibleConnector(OpenAiChatModel.builder().options(options.build()).build(), enabled);
    }

    /** 提供框架合并请求参数和预算预留所需的模型选项。 */
    @Override
    public ChatOptions getOptions() {
        return delegate.getOptions();
    }

    /** 校验启停状态后执行同步推理。 */
    @Override
    public ChatResponse call(Prompt prompt) {
        checkEnabled();
        return delegate.call(prompt);
    }

    /** 在订阅时校验状态，将取消信号传递给上游。 */
    @Override
    public Flux<ChatResponse> stream(Prompt prompt) {
        return Flux.defer(() -> {
            checkEnabled();
            return delegate.stream(prompt);
        });
    }

    private void checkEnabled() {
        if (!enabled.getAsBoolean()) throw new IllegalStateException("Model connector disabled");
    }
}
