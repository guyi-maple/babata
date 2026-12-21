package cc.guyimaple.project.agent.trigger;

import cc.guyimaple.project.agent.message.AgentRequest;

public record AgentTrigger(String agent, AgentRequest request) {
}
