package cc.guyimaple.project.agent.trigger;

import cc.guyimaple.project.agent.AgentFactory;
import cc.guyimaple.project.agent.message.ContentBlock;
import lombok.AllArgsConstructor;
import reactor.core.publisher.Flux;

@AllArgsConstructor
public class DefaultAgentTriggerExecutor implements AgentTriggerExecutor {

    private final AgentFactory factory;

    @Override
    public Flux<ContentBlock> execute(AgentTrigger trigger) {
        return this.factory.create(trigger.agent(), trigger.conversationId(), trigger.modelKey()).stream(trigger.messages(), trigger.conversationId());
    }

}
