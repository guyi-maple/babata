package cc.guyimaple.project.agent.trigger;

import cc.guyimaple.project.agent.message.ContentBlock;
import reactor.core.publisher.Flux;

/** 约定从触发参数启动一次智能体调用。 */
public interface AgentTriggerExecutor {

    /** 依据触发参数选择实例并返回响应内容流。 */
    Flux<ContentBlock> execute(AgentTrigger trigger);

}
