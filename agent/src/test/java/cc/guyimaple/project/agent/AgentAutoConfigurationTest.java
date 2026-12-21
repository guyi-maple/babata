package cc.guyimaple.project.agent;

import cc.guyimaple.project.agent.chat.ChatProviderFactory;
import cc.guyimaple.project.agent.chat.ChatProvider;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

class AgentAutoConfigurationTest {
    @Test
    void registersFactoriesWithApplicationBeans() {
        Agent agent = mock(Agent.class, withSettings().mockMaker("mock-maker-proxy"));
        ChatProvider provider = mock(ChatProvider.class, withSettings().mockMaker("mock-maker-proxy"));
        org.mockito.Mockito.when(agent.getCode()).thenReturn("test");
        org.mockito.Mockito.when(provider.getCode()).thenReturn("test");
        new ApplicationContextRunner().withUserConfiguration(TestConfiguration.class)
                .withBean(Agent.class, () -> agent)
                .withBean(ChatProvider.class, () -> provider)
                .run(context -> {
                    assertThat(context.getBean(AgentFactory.class).get("test")).isSameAs(agent);
                    assertThat(context.getBean(ChatProviderFactory.class).get("test")).isSameAs(provider);
                });
    }

    @Test
    void discoversAgentConfiguration() throws Exception {
        Class.forName("org.springframework.ai.agent.AgentLifecycle");
        new ApplicationContextRunner()
                .withUserConfiguration(TestConfiguration.class)
                .run(context -> assertThat(context).hasSingleBean(AgentAutoConfiguration.class));
    }
}
