package cc.guyimaple.project.agent.registry;

import java.util.List;
import java.util.UUID;

/** 保存待发布的模型、指令和经过去重校验的能力引用。 */
public record AgentDraft(UUID modelProfileId, String instructions, List<String> capabilityRefs) {
    public AgentDraft {
        if (modelProfileId == null || instructions == null || instructions.isBlank() || instructions.length() > 32000) {
            throw new IllegalArgumentException("Invalid draft");
        }
        // 使用不可变副本，避免校验后外部修改工具授权范围。
        if (capabilityRefs == null) capabilityRefs = List.of();
        if (capabilityRefs.size() > 64 || capabilityRefs.stream().anyMatch(ref -> ref == null || ref.isBlank())
                || capabilityRefs.stream().distinct().count() != capabilityRefs.size()) {
            throw new IllegalArgumentException("Invalid capabilities");
        }
        capabilityRefs = List.copyOf(capabilityRefs);
    }
}
