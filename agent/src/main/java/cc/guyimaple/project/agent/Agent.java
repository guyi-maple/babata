package cc.guyimaple.project.agent;

import cc.guyimaple.project.agent.message.AgentRequest;
import cc.guyimaple.project.agent.message.ContentBlock;
import reactor.core.publisher.Flux;

import java.util.List;

/**
 * 可执行的Agent图
 */
public interface Agent {

    String getCode();

    Flux<ContentBlock> stream(AgentRequest message);

}
