package cc.guyimaple.project.agent;

import cc.guyimaple.project.agent.message.FinishContentBlock;
import cc.guyimaple.project.agent.message.TextContentBlock;
import cc.guyimaple.project.agent.trigger.AgentTrigger;
import cc.guyimaple.project.agent.trigger.DefaultAgentTriggerExecutor;
import cc.guyimaple.project.babata.common.agent.domain.entity.AgentEntity;
import cc.guyimaple.project.babata.common.agent.domain.repository.AgentRepository;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 验证多轮调用的历史保留和会话间隔离。 */
class AgentConversationTest {

    @Test
    void replaysOnlyTurnsFromTheSameConversation() {
        List<List<String>> inputs = new ArrayList<>();
        ChatModel model = new ChatModel() {
            /** 记录模型收到的历史并按调用顺序生成回复。 */
            @Override
            public ChatResponse call(Prompt prompt) {
                inputs.add(prompt.getInstructions().stream().map(Message::getText).toList());
                return new ChatResponse(List.of(new Generation(new AssistantMessage("reply-" + inputs.size()))));
            }

            /** 将记录输入后的回复作为单个流事件发出。 */
            @Override
            public Flux<ChatResponse> stream(Prompt prompt) {
                return Flux.just(call(prompt));
            }
        };
        AgentRepository repository = mock(AgentRepository.class);
        when(repository.findByCode("test")).thenReturn(new AgentEntity());
        var config = new AgentAutoConfiguration();
        var clients = config.chatClientFactory(key -> model, config.sessionService());
        var executor = new DefaultAgentTriggerExecutor(new SampleAgentFactory(config.sampleAgentService(repository, clients)));

        send(executor, "a", "remember blue");
        send(executor, "b", "remember red");
        send(executor, "a", "which color?");
        send(executor, "a", "repeat");

        assertThat(inputs).containsExactly(
                List.of("remember blue"),
                List.of("remember red"),
                List.of("remember blue", "reply-1", "which color?"),
                List.of("remember blue", "reply-1", "which color?", "reply-3", "repeat"));
    }

    private void send(DefaultAgentTriggerExecutor executor, String id, String text) {
        var blocks = executor.execute(new AgentTrigger("test", "model", List.of(new TextContentBlock(text)), id))
                .collectList().block(Duration.ofSeconds(10));
        assertThat(blocks).last().isInstanceOf(FinishContentBlock.class);
    }
}
