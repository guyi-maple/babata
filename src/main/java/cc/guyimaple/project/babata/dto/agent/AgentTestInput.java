package cc.guyimaple.project.babata.dto.agent;

/** 指定调试文本以及可选的目标版本。 */
public record AgentTestInput(Long versionId, String text) {}
