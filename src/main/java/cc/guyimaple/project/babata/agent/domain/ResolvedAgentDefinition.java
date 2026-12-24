package cc.guyimaple.project.babata.agent.domain;

import cc.guyimaple.project.babata.common.domain.AgentVersionRef;
import cc.guyimaple.project.babata.agent.domain.enums.AgentKind;

import java.util.List;
import java.util.Objects;

/** 传递已验证的版本、模型、指令和能力引用。 */
public record ResolvedAgentDefinition(AgentVersionRef version, AgentKind kind, Long modelRevisionId,
                                      String instructions, List<String> capabilityRefs) {
    public ResolvedAgentDefinition {
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(modelRevisionId, "modelRevisionId");
        Objects.requireNonNull(instructions, "instructions");
        capabilityRefs = List.copyOf(capabilityRefs);
    }
}
