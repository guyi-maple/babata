package cc.guyimaple.project.agent.trigger;

import cc.guyimaple.project.agent.message.ContentBlock;

import java.util.List;

public record AgentTrigger(String agent, String modelKey, List<ContentBlock> messages, String conversationId) {
}
