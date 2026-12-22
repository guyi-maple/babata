package cc.guyimaple.project.agent;

import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.session.advisor.SessionAdvisors;
import org.springframework.ai.session.compaction.TurnCountTrigger;
import org.springframework.ai.session.compaction.WindowCompactionStrategy;

import java.util.Optional;

@RequiredArgsConstructor
public class DefaultChatClientFactory implements ChatClientFactory {

    private final ChatModelFactory factory;
    private final SessionService sessions;

    @Override
    public ChatClient.Builder create(String modelKey, String conversationId) {
        ChatModel model = Optional.ofNullable(this.factory.get(modelKey))
                .orElseThrow(() -> new RuntimeException("chat model not found"));
        return this.create(model, conversationId);
    }

    @Override
    public ChatClient.Builder create(ChatModel model, String conversationId) {
        return ChatClient.builder(model)
                .defaultAdvisors(SessionAdvisors.builder(sessions)
                        .compaction(new TurnCountTrigger(10), WindowCompactionStrategy.builder().lastTurns(10).build())
                        .build())
                .defaultAdvisors(SessionAdvisors.session(conversationId));
    }
}
