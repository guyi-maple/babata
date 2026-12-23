package cc.guyimaple.project.application;

import cc.guyimaple.project.agent.message.ContentBlock;
import cc.guyimaple.project.agent.message.TextContentBlock;
import cc.guyimaple.project.agent.trigger.AgentTrigger;
import cc.guyimaple.project.agent.trigger.AgentTriggerExecutor;
import cc.guyimaple.project.babata.capability.service.impl.CapabilityDispatcherImpl;
import cc.guyimaple.project.babata.security.SecurityConfiguration;
import cc.guyimaple.project.babata.task.service.impl.ManualTaskServiceImpl;
import cc.guyimaple.project.babata.task.service.impl.TaskRunServiceImpl;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Scanner;
import java.util.UUID;

/** 启动后端并配置组件、实体与仓库的扫描边界。 */
@SpringBootApplication(scanBasePackages = {"cc.guyimaple.project.application", "cc.guyimaple.project.api", "cc.guyimaple.project.babata.orchestration", "cc.guyimaple.project.babata.device"})
@Import({SecurityConfiguration.class, CapabilityDispatcherImpl.class, TaskRunServiceImpl.class, ManualTaskServiceImpl.class})
@EntityScan(basePackages = {"cc.guyimaple.project.babata.common", "cc.guyimaple.project.babata.task", "cc.guyimaple.project.babata.orchestration", "cc.guyimaple.project.babata.device"})
@EnableJpaRepositories(basePackages = {"cc.guyimaple.project.babata.common", "cc.guyimaple.project.babata.task", "cc.guyimaple.project.babata.orchestration", "cc.guyimaple.project.babata.device"})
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
