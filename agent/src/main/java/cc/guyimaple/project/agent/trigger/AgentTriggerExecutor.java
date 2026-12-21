package cc.guyimaple.project.agent.trigger;

import cc.guyimaple.project.agent.message.AgentResponse;

public interface AgentTriggerExecutor {

    AgentResponse execute(AgentTrigger trigger);

}
