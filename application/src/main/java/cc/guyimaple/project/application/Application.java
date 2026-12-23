package cc.guyimaple.project.application;

import cc.guyimaple.project.agent.message.ContentBlock;
import cc.guyimaple.project.agent.message.TextContentBlock;
import cc.guyimaple.project.agent.trigger.AgentTrigger;
import cc.guyimaple.project.agent.trigger.AgentTriggerExecutor;
import cc.guyimaple.project.babata.conversation.ConversationConfiguration;
import cc.guyimaple.project.babata.task.TaskConfiguration;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Scanner;
import java.util.UUID;

/** 组合会话与任务服务，保留统一的 Web 和命令行入口。 */
@SpringBootApplication
@Import({TaskConfiguration.class, ConversationConfiguration.class})
public class Application {

    /** 传递启动参数并初始化 Spring 应用上下文。 */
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
