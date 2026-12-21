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
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Scanner;
import java.util.UUID;

@SpringBootApplication
@EntityScan(basePackages = "cc.guyimaple.project.babata.common.domain.entity")
@EnableJpaRepositories(basePackages = "cc.guyimaple.project.babata.common.domain.repository")
public class Application {

    static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }

    @Bean
    CommandLineRunner runAgent(AgentTriggerExecutor executor) {
        return args -> {
            String id = UUID.randomUUID().toString();
            Scanner scanner = new Scanner(System.in);
            while (scanner.hasNextLine()) {
                Flux<ContentBlock> executed = executor.execute(new AgentTrigger(
                        "test",
                        new AgentRequest("deepseek", List.of(new TextContentBlock(scanner.nextLine())), id)
                ));
                executed.doOnNext(System.out::print).blockLast();
            }
        };
    }
}
