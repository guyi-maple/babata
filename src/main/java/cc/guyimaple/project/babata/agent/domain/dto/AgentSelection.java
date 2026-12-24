package cc.guyimaple.project.babata.agent.domain.dto;

/** 已核对账户归属的智能体与固定发布版本，名称用于生成默认会话标题。 */
public record AgentSelection(Long agentId, Long versionId, String name) {}
