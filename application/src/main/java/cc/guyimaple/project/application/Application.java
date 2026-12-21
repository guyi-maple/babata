package cc.guyimaple.project.application;

import cc.guyimaple.project.agent.Agent;
import cc.guyimaple.project.agent.message.AgentRequest;
import cc.guyimaple.project.agent.message.AgentResponse;
import cc.guyimaple.project.agent.message.ContentBlock;
import cc.guyimaple.project.agent.message.TextContentBlock;
import cc.guyimaple.project.agent.chat.ChatProvider;
import cc.guyimaple.project.agent.chat.ChatProviderFactory;
import cc.guyimaple.project.agent.chat.OpenAiChatProvider;
import cc.guyimaple.project.agent.trigger.AgentTrigger;
import cc.guyimaple.project.agent.trigger.AgentTriggerExecutor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.metadata.FinishReasonCategory;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.session.advisor.SessionAdvisors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

import java.util.List;
import java.util.Scanner;
import java.util.UUID;

@SpringBootApplication
public class Application {

    static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }

    // 测试数据
    @Bean
    public ChatProvider testModelProvider(@Value("${model.factory.test.base-url}") String baseUrl,
                                          @Value("${model.factory.test.api-key}") String apiKey,
                                          @Value("${model.factory.test.model}") String model) {
        return new OpenAiChatProvider("test", baseUrl, apiKey, model);
    }
    @Bean
    public Agent testAgent(ChatProviderFactory factory) {
        return new Agent() {
            @Override
            public String getCode() {
                return "test";
            }

            @Override
            public AgentResponse call(AgentRequest message) {
                ChatClient client = factory.get(message.model()).get();
                ChatResponse response = client.prompt()
                        .advisors(SessionAdvisors.session(message.conversationId()))
                        .user(((TextContentBlock) message.messages().getFirst()).text())
                        .call()
                        .chatResponse();
                return new AgentResponse(
                        List.of(new TextContentBlock(response.getResult().getOutput().getText())),
                        response.hasFinishReasonCategory(FinishReasonCategory.COMPLETED) ? FinishReasonCategory.COMPLETED : null,
                        response.getMetadata().getUsage()
                );
            }
        };
    }

    @Bean
    CommandLineRunner runAgent(AgentTriggerExecutor executor) {
        return args -> {
            String id = UUID.randomUUID().toString();
            Scanner scanner = new Scanner(System.in);
            while (scanner.hasNextLine()) {
                TextContentBlock block = (TextContentBlock) executor.execute(new AgentTrigger(
                        "test",
                        new AgentRequest("test", List.of(new TextContentBlock(scanner.nextLine())), id)
                )).messages().getFirst();
                System.out.println(block.text());
            }
        };
    }
}
