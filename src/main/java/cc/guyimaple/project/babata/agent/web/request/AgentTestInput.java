package cc.guyimaple.project.babata.agent.web.request;

/** 指定调试文本以及可选的目标版本。 */
public record AgentTestInput(Long versionId, String text) {}
