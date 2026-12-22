package cc.guyimaple.project.agent.registry;

import java.util.UUID;

/** 指定调试文本以及可选的目标版本。 */
public record AgentTestInput(UUID versionId, String text) {}
