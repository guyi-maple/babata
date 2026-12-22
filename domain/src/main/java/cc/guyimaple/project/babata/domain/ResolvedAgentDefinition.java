package cc.guyimaple.project.babata.domain;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** 传递已验证的版本、模型、指令和能力引用。 */
public record ResolvedAgentDefinition(AgentVersionRef version, AgentKind kind, UUID modelProfileId,
                                      String instructions, List<String> capabilityRefs) {
    public ResolvedAgentDefinition {
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(modelProfileId, "modelProfileId");
        Objects.requireNonNull(instructions, "instructions");
        capabilityRefs = List.copyOf(capabilityRefs);
    }
}
