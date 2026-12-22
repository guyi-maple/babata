package cc.guyimaple.project.agent;

import cc.guyimaple.project.agent.service.SampleAgentService;
import lombok.RequiredArgsConstructor;

/** 为示例类型提供基于持久化配置的智能体工厂。 */
@RequiredArgsConstructor
public class SampleAgentFactory implements AgentFactory {

    private final SampleAgentService service;

    /** 返回示例智能体对应的类型标识。 */
    @Override
    public String forType() {
        return "Sample-Agent";
    }

    /** 委托配置服务按代码创建绑定当前会话的智能体。 */
    @Override
    public Agent create(String code, String conversationId, String modelKey) {
        return service.create(code, conversationId, modelKey);
    }
}
