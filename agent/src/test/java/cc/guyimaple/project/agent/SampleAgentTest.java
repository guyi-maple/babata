package cc.guyimaple.project.agent;

import cc.guyimaple.project.agent.chat.ChatProvider;
import cc.guyimaple.project.agent.message.AgentRequest;
import cc.guyimaple.project.agent.message.FinishContentBlock;
import cc.guyimaple.project.agent.message.TextContentBlock;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.InMemorySessionRepository;
import org.springframework.ai.session.advisor.SessionAdvisors;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

class SampleAgentTest {
    @Test
    void startsAnIndependentRunForEachSubscription() {
        var prompts = new CopyOnWriteArrayList<Prompt>();
        var model = new ChatModel() {
            @Override
            public ChatResponse call(Prompt prompt) {
                throw new AssertionError("Expected streaming");
            }

            @Override
            public Flux<ChatResponse> stream(Prompt prompt) {
                prompts.add(prompt);
                return Flux.just("hello", " world")
                        .map(text -> new ChatResponse(List.of(new Generation(new AssistantMessage(text)))));
            }
        };
        var sessions = DefaultSessionService.builder()
                .sessionRepository(InMemorySessionRepository.builder().build())
                .build();
        var client = ChatClient.builder(model)
                .defaultAdvisors(SessionAdvisors.builder(sessions).build())
                .build();
        var provider = new ChatProvider() {
            @Override
            public String getCode() { return "test"; }

            @Override
            public ChatClient get() { return client; }
        };
        var agent = new SampleAgent("test", List.of("first", "second"), Map.of(), code -> provider);
        var stream = agent.stream(new AgentRequest("test", List.of(new TextContentBlock("hi"))));

        assertThat(prompts).isEmpty();
        for (int i = 0; i < 2; i++) {
            var blocks = stream.collectList().block(Duration.ofSeconds(5));
            assertThat(blocks).hasSize(3).startsWith(new TextContentBlock("hello"), new TextContentBlock(" world"));
            assertThat(blocks.getLast()).isInstanceOf(FinishContentBlock.class);
        }
        assertThat(prompts).hasSize(2);
        assertThat(prompts.getFirst().getSystemMessage().getText()).isEqualTo("first\nsecond");
        assertThat(prompts.get(1).getInstructions()).extracting(message -> message.getText())
                .containsExactly("first\nsecond", "hi", "hello world", "hi");

        agent.stream(new AgentRequest("test", List.of(new TextContentBlock("other"))))
                .blockLast(Duration.ofSeconds(5));
        assertThat(prompts.getLast().getInstructions()).extracting(message -> message.getText())
                .containsExactly("first\nsecond", "other");
    }
}
