package cc.guyimaple.project.agent.service.impl;

import cc.guyimaple.project.agent.Agent;
import cc.guyimaple.project.agent.ChatClientFactory;
import cc.guyimaple.project.agent.SampleAgent;
import cc.guyimaple.project.agent.service.SampleAgentService;
import cc.guyimaple.project.babata.common.agent.domain.entity.AgentEntity;
import cc.guyimaple.project.babata.common.agent.domain.repository.AgentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.client.ChatClient;

/** 从智能体仓库读取示例配置并构造聊天实例。 */
@RequiredArgsConstructor
public class SampleAgentServiceImpl implements SampleAgentService {

    private final AgentRepository repository;
    private final ChatClientFactory factory;

    /** 查询代码对应的实体，存在时组合系统提示、参数和客户端。 */
    @Override
    public Agent create(String code, String conversationId, String modelKey) {
        AgentEntity entity = repository.findByCode(code);
        if (entity == null) {
            return null;
        }
        ChatClient.Builder builder = factory.create(modelKey, conversationId);
        return new SampleAgent(entity.getSystem(), entity.getParams(), builder);
    }

}
