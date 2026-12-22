package cc.guyimaple.project.agent.service;

import cc.guyimaple.project.agent.Agent;

/** 约定按示例配置构建可执行智能体。 */
public interface SampleAgentService {
    /** 按代码读取提示配置并绑定模型和会话。 */
    Agent create(String code, String conversationId, String modelKey);
}
