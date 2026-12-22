package cc.guyimaple.project.agent.trigger;

import cc.guyimaple.project.agent.AgentFactory;
import cc.guyimaple.project.agent.message.ContentBlock;
import lombok.AllArgsConstructor;
import reactor.core.publisher.Flux;

/** 使用智能体工厂执行会话触发请求。 */
@AllArgsConstructor
public class DefaultAgentTriggerExecutor implements AgentTriggerExecutor {

    private final AgentFactory factory;

    /** 创建会话实例后将触发消息转交给流式接口。 */
    @Override
    public Flux<ContentBlock> execute(AgentTrigger trigger) {
        return this.factory.create(trigger.agent(), trigger.conversationId(), trigger.modelKey())
                .stream(trigger.messages(), trigger.conversationId());
    }

}
