package cc.guyimaple.project.agent.registry;

import cc.guyimaple.project.babata.domain.AgentKind;

import java.util.UUID;

/** 汇总智能体基本信息、当前版本、修订号及草稿状态。 */
public record AgentDefinition(UUID id, String name, String description, AgentKind kind,
                              UUID currentVersionId, long version, boolean hasDraft) {}
