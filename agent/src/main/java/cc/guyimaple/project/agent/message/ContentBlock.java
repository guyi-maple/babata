package cc.guyimaple.project.agent.message;

import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;

public sealed interface ContentBlock permits TextContentBlock {

    String contentType();

    static Message[] toMessages(AgentRequest message) {
        return message.messages().stream()
                .map(msg -> {
                    return switch (msg) {
                        case TextContentBlock block -> new UserMessage(block.text());
                    };
                })
                .toArray(Message[]::new);
    }


}
