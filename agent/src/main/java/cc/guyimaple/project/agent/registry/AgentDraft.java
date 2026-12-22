package cc.guyimaple.project.agent.registry;

import java.util.List;
import java.util.UUID;

public record AgentDraft(UUID modelProfileId, String instructions, List<String> capabilityRefs) {
    public AgentDraft {
        if (modelProfileId == null || instructions == null || instructions.isBlank() || instructions.length() > 32000) {
            throw new IllegalArgumentException("Invalid draft");
        }
        if (capabilityRefs == null) capabilityRefs = List.of();
        if (capabilityRefs.size() > 64 || capabilityRefs.stream().anyMatch(ref -> ref == null || ref.isBlank())
                || capabilityRefs.stream().distinct().count() != capabilityRefs.size()) {
            throw new IllegalArgumentException("Invalid capabilities");
        }
        capabilityRefs = List.copyOf(capabilityRefs);
    }
}
