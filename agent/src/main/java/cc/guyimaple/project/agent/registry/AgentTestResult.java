package cc.guyimaple.project.agent.registry;

import cc.guyimaple.project.babata.domain.TokenUsage;
import java.util.UUID;

public record AgentTestResult(UUID versionId, String output, UUID runId, TokenUsage usage) {}
