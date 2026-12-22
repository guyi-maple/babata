package cc.guyimaple.project.agent.registry;

import cc.guyimaple.project.babata.domain.AgentKind;

import java.time.Instant;
import java.util.UUID;

/** 对外展示不可变版本快照及其发布时间。 */
public record PublishedAgent(UUID id, UUID agentId, int versionNo, AgentKind kind,
                             AgentDraft configuration, Instant publishedAt) {}
