package cc.guyimaple.project.agent;

import cc.guyimaple.project.agent.message.AgentRequest;
import cc.guyimaple.project.agent.message.AgentResponse;

/**
 * 可执行的Agent图
 */
public interface Agent {

    String getCode();

    AgentResponse call(AgentRequest message);

}
