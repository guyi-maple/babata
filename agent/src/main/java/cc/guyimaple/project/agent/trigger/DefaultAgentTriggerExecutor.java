package cc.guyimaple.project.agent.trigger;

import cc.guyimaple.project.agent.AgentFactory;
import cc.guyimaple.project.agent.message.AgentResponse;
import lombok.AllArgsConstructor;

@AllArgsConstructor
public class DefaultAgentTriggerExecutor implements AgentTriggerExecutor {

    private final AgentFactory factory;

    @Override
    public AgentResponse execute(AgentTrigger trigger) {
        return this.factory.get(trigger.agent()).call(trigger.request());
    }

}
