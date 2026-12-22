package cc.guyimaple.project.agent;


import cc.guyimaple.project.babata.common.domain.entity.agent.AgentEntity;
import cc.guyimaple.project.babata.common.domain.repository.agent.AgentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.client.ChatClient;

@RequiredArgsConstructor
public class SampleAgentFactory implements AgentFactory {


    private final AgentRepository repository;
    private final ChatClientFactory factory;


    @Override
    public String forType() {
        return "Sample-Agent";
    }

    @Override
    public Agent create(String code, String conversationId, String modelKey) {
        AgentEntity entity = repository.findByCode(code);
        if (entity == null) {
            return null;
        }
        ChatClient.Builder builder = factory.create(modelKey, conversationId);
        return new SampleAgent(entity.getSystem(), entity.getParams(), builder);
    }

}
