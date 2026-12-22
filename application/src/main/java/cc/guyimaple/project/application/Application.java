package cc.guyimaple.project.application;

import cc.guyimaple.project.agent.message.ContentBlock;
import cc.guyimaple.project.agent.message.TextContentBlock;
import cc.guyimaple.project.agent.trigger.AgentTrigger;
import cc.guyimaple.project.agent.trigger.AgentTriggerExecutor;
import cc.guyimaple.project.babata.security.SecurityConfiguration;
import cc.guyimaple.project.babata.capability.CapabilityDispatcher;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Scanner;
import java.util.UUID;

@SpringBootApplication(scanBasePackageClasses = {Application.class, cc.guyimaple.project.api.AccountController.class})
@Import({SecurityConfiguration.class, CapabilityDispatcher.class})
@EntityScan(basePackages = "cc.guyimaple.project.babata.common.domain.entity")
@EnableJpaRepositories(basePackages = "cc.guyimaple.project.babata.common.domain.repository")
public class Application {

    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }

    @Bean
    @Profile("cli")
    CommandLineRunner runAgent(AgentTriggerExecutor executor) {
        return args -> {
            String id = UUID.randomUUID().toString();
            Scanner scanner = new Scanner(System.in);
            while (scanner.hasNextLine()) {
                Flux<ContentBlock> executed = executor.execute(new AgentTrigger(
                        "test",
                        "deepseek", List.of(new TextContentBlock(scanner.nextLine())), id
                ));
                executed.doOnNext(System.out::print).blockLast();
            }
        };
    }
}
