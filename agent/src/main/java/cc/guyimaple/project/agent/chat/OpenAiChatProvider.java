package cc.guyimaple.project.agent.chat;

import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.InMemorySessionRepository;
import org.springframework.ai.session.advisor.SessionAdvisors;
import org.springframework.ai.session.compaction.TurnCountTrigger;
import org.springframework.ai.session.compaction.WindowCompactionStrategy;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;

@RequiredArgsConstructor
public class OpenAiChatProvider implements ChatProvider {

    private final String code;
    private final String baseUrl;
    private final String apiKey;
    private final String model;

    private volatile ChatClient client;

    @Override
    public String getCode() {
        return this.code;
    }

    @Override
    public ChatClient get() {
        if (this.client == null) {
            synchronized (this) {
                if (this.client == null) {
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
            }
        }
        return this.client;
    }
}
