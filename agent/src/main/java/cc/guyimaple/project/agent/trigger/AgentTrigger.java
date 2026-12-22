package cc.guyimaple.project.agent.trigger;

import cc.guyimaple.project.agent.message.ContentBlock;

import java.util.List;

/** 封装触发智能体所需的代码、模型、消息和会话标识。 */
public record AgentTrigger(String agent, String modelKey, List<ContentBlock> messages, String conversationId) {
}
