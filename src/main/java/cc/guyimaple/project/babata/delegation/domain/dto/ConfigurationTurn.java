package cc.guyimaple.project.babata.delegation.domain.dto;

/** 会话服务从已持久化消息填充来源，模型只能建议配置命令。 */
public record ConfigurationTurn(long conversationId, long messageId, ConfigurationCommand command) {}
