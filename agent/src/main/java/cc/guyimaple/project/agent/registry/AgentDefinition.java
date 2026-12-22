package cc.guyimaple.project.agent.registry;

import cc.guyimaple.project.babata.domain.AgentKind;
import java.util.UUID;

public record AgentDefinition(UUID id, String name, String description, AgentKind kind,
                              UUID currentVersionId, long version, boolean hasDraft) {}
