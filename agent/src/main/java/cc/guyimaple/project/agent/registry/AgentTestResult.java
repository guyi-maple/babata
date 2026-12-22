package cc.guyimaple.project.agent.registry;

import cc.guyimaple.project.babata.domain.TokenUsage;

import java.util.UUID;

/** 返回调试运行使用的版本、输出、运行标识和用量。 */
public record AgentTestResult(UUID versionId, String output, UUID runId, TokenUsage usage) {}
