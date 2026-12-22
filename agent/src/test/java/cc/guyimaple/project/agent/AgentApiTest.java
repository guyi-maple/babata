package cc.guyimaple.project.agent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.agent.InteractionRequiredException;
import org.springframework.ai.agent.chatclient.ChatClientAgent;
import org.springframework.ai.agent.checkpoint.CheckpointFeature;
import org.springframework.ai.agent.checkpoint.FileCheckpointStore;
import org.springframework.ai.agent.graph.GraphAgent;
import org.springframework.ai.agent.graph.ModelGraphAgent;
import org.springframework.ai.agent.graph.builtins.AgentNodes;
import org.springframework.ai.agent.tools.AgentTools;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.graph.Graph;
import reactor.core.publisher.Flux;

import java.io.File;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 通过脚本模型验证图执行、工具调用、中断恢复和取消。 */
@Timeout(15)
class AgentApiTest {
    private final ChatModel model = new ChatModel() {
        /** 构造固定文本的模型响应供断言。 */
        @Override
        public ChatResponse call(Prompt prompt) {
            return new ChatResponse(List.of(new Generation(new AssistantMessage("scripted"))));
        }

        /** 将脚本响应封装为单元素流。 */
        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return Flux.just(call(prompt));
        }
    };

    @Test
    void graphAndToolInvokeTheSameChild() {
        var child = ChatClientAgent.builder(ChatClient.create(model))
                .name("answer").description("Return a scripted answer").build();
        var graph = Graph.sequence(AgentNodes.subAgent("child", child)).build();
        assertEquals("scripted", GraphAgent.builder(graph).build().result("question").output());
        assertEquals("\"scripted\"", AgentTools.asToolCallback(child).call("\"question\""));
    }

    @Test
    void modelGraphInvokesModel() {
        var graph = Graph.sequence(AgentNodes.callModel("answer")).build();
        var agent = ModelGraphAgent.builder(graph, model).build();
        assertEquals("scripted", agent.result("question").output().getText());
    }

    @Test
    void restoresInterruptedGraphFromFile(@TempDir File dir) {
        var first = AgentNodes.contributeMessage("input", String.class, AssistantMessage::new);
        var wait = AgentNodes.interrupt("confirm", String.class, String.class, input -> input);
        var graph = Graph.sequence(first).then(wait).build();
        var agent = GraphAgent.builder(graph)
                .enable(new CheckpointFeature(new FileCheckpointStore(dir))).build();
        var pause = assertThrows(InteractionRequiredException.class, () -> agent.result("continue?"));
        var restored = GraphAgent.builder(graph)
                .enable(new CheckpointFeature(new FileCheckpointStore(dir))).build();
        assertEquals("yes", restored.resumeResult(pause.getRunId(), "yes").output());
    }

    @Test
    void cancellingRunInterruptsBlockedModel() throws Exception {
        var started = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        ChatModel blocked = prompt -> {
            started.countDown();
            try {
                Thread.sleep(10000);
            } catch (InterruptedException ex) {
                interrupted.countDown();
                Thread.currentThread().interrupt();
            }
            return model.call(prompt);
        };
        var agent = ChatClientAgent.of(ChatClient.create(blocked));
        try (var run = agent.run("question", org.springframework.ai.agent.RunIdentification.random(), false)) {
            assertTrue(started.await(3, TimeUnit.SECONDS));
            run.cancel();
            assertTrue(interrupted.await(3, TimeUnit.SECONDS));
        }
    }
}
