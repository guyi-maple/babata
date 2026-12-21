package cc.guyimaple.project.agent;


import cc.guyimaple.project.agent.chat.ChatProviderFactory;
import cc.guyimaple.project.agent.message.AgentRequest;
import cc.guyimaple.project.agent.message.ContentBlock;
import cc.guyimaple.project.babata.common.domain.entity.agent.AgentEntity;
import cc.guyimaple.project.babata.common.domain.repository.agent.AgentRepository;
import lombok.RequiredArgsConstructor;
import reactor.core.publisher.Flux;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@RequiredArgsConstructor
public class DefaultAgentFactory implements AgentFactory {

    private static final Agent NONE_AGENT = new Agent() {
        @Override
        public String getCode() {
            return "none";
        }
        @Override
        public Flux<ContentBlock> stream(AgentRequest message) {
            return null;
        }
    };

    private final AgentRepository repository;
    private final ChatProviderFactory factory;
    private final Map<String, Agent> agents = new ConcurrentHashMap<>();

    @Override
    public Agent get(String code) {
        Agent agent = this.agents.get(code);
        if (agent == null) {
            synchronized (code.intern()) {
                AgentEntity entity = repository.findByCode(code);
                if (entity == null) {
                    agent = NONE_AGENT;
                } else {
                    agent = new SampleAgent(entity.getCode(), entity.getSystem(), entity.getParams(), factory);
                }
                this.agents.put(code, agent);
            }
        }

        if (agent == NONE_AGENT) {
            return null;
        }

        return agent;
    }

}
