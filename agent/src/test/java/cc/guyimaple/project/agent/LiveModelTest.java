package cc.guyimaple.project.agent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.agent.chatclient.ChatClientAgent;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;

import static org.junit.jupiter.api.Assertions.assertFalse;

/** 在显式启用时验证真实模型端点返回非空内容。 */
class LiveModelTest {
    @Test
    @Timeout(60)
    @EnabledIfEnvironmentVariable(named = "BABATA_LIVE_TEST", matches = "true")
    void receivesLiveReply() throws Exception {
        var options = OpenAiChatOptions.builder()
                .baseUrl(System.getenv("BABATA_MODEL_URL"))
                .apiKey(System.getenv("BABATA_MODEL_KEY"))
                .model(System.getenv("BABATA_MODEL_NAME")).build();
        var model = OpenAiChatModel.builder().options(options).build();
        var agent = ChatClientAgent.of(ChatClient.create(model));
        try (var run = agent.run("Reply with OK")) {
            assertFalse(run.output().isBlank());
        }
    }
}
