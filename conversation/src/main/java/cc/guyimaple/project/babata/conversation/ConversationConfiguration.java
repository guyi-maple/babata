package cc.guyimaple.project.babata.conversation;

import cc.guyimaple.project.agent.config.AgentConfiguration;
import cc.guyimaple.project.agent.registry.service.AgentConnectorService;
import cc.guyimaple.project.babata.conversation.domain.repository.ConversationRepository;
import cc.guyimaple.project.babata.conversation.domain.repository.ConversationTurnRepository;
import cc.guyimaple.project.babata.conversation.domain.repository.MessageRepository;
import cc.guyimaple.project.babata.conversation.service.ConversationService;
import cc.guyimaple.project.babata.conversation.service.impl.ConversationServiceImpl;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.transaction.support.TransactionTemplate;

/** 注册会话业务的服务和持久层，独立启动与组合部署共用同一配置。 */
@Configuration(proxyBeanMethods = false)
@Import({AgentConfiguration.class})
@ComponentScan({"cc.guyimaple.project.babata.conversation"})
@EntityScan({"cc.guyimaple.project.babata.conversation.domain.entity"})
@EnableJpaRepositories({"cc.guyimaple.project.babata.conversation.domain.repository"})
public class ConversationConfiguration {
    @Bean
    ConversationService conversations(ConversationRepository conversations, ConversationTurnRepository turns,
                                      MessageRepository messages, AgentConnectorService agents, TransactionTemplate tx,
                                      OwnerContext owners,
                                      cc.guyimaple.project.babata.conversation.domain.repository.AssistantBindingRepository bindings,
                                      cc.guyimaple.project.babata.security.domain.repository.AccountRepository accounts,
                                      cc.guyimaple.project.babata.tasksdk.service.TaskClient tasks) {
        return new ConversationServiceImpl(conversations, turns, messages, agents,
                tx, owners::currentId, bindings, accounts, tasks);
    }
}
