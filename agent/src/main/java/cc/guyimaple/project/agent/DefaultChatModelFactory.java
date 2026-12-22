package cc.guyimaple.project.agent;

import org.springframework.ai.chat.model.ChatModel;
import java.util.function.Function;

/** Resolves each call in the current account. Never share clients by profile name. */
public record DefaultChatModelFactory(Function<String, ChatModel> resolve) implements ChatModelFactory {
    @Override
    public ChatModel get(String code) {
        return resolve.apply(code);
    }
}
