package cc.guyimaple.project.agent.chat;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.InMemorySessionRepository;
import org.springframework.ai.session.advisor.SessionAdvisors;
import org.springframework.ai.session.compaction.TurnCountTrigger;
import org.springframework.ai.session.compaction.WindowCompactionStrategy;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;

public final class OpenAiChatProvider implements ChatProvider {

    private final String code;
    private final ChatClient client;

    public OpenAiChatProvider(String code, String baseUrl, String apiKey, String model) {
        this.code = code;
        var chatModel = OpenAiChatModel.builder()
                .options(OpenAiChatOptions.builder()
                        .baseUrl(baseUrl)
                        .apiKey(apiKey)
                        .model(model)
                        .build())
                .build();
        var sessions = DefaultSessionService.builder()
                .sessionRepository(InMemorySessionRepository.builder().build())
                .build();
        this.client = ChatClient.builder(chatModel)
                .defaultAdvisors(SessionAdvisors.builder(sessions)
                        .compaction(new TurnCountTrigger(10), WindowCompactionStrategy.builder().lastTurns(10).build())
                        .build())
                .build();
    }

    @Override
    public String getCode() {
        return code;
    }

    @Override
    public ChatClient get() {
        return client;
    }
}
