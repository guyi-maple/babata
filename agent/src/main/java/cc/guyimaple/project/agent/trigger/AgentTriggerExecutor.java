package cc.guyimaple.project.agent.trigger;

import cc.guyimaple.project.agent.message.ContentBlock;
import reactor.core.publisher.Flux;

public interface AgentTriggerExecutor {

    Flux<ContentBlock> execute(AgentTrigger trigger);

}
