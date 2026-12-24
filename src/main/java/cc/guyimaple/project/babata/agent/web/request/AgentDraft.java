package cc.guyimaple.project.babata.agent.web.request;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.util.List;

/** 保存待发布的模型、指令和经过去重校验的能力引用。 */
public record AgentDraft(
        @JsonFormat(shape = JsonFormat.Shape.STRING) Long modelConnectorId,
        String instructions,
        List<String> capabilityRefs) {
    public AgentDraft {
        if (modelConnectorId == null || instructions == null || instructions.isBlank() || instructions.length() > 32000) {
            throw new IllegalArgumentException("Invalid draft");
        }
        // 使用不可变副本，保留历史配置中的工具引用。
        if (capabilityRefs == null) capabilityRefs = List.of();
        if (capabilityRefs.size() > 64 || capabilityRefs.stream().anyMatch(ref -> ref == null || ref.isBlank())
                || capabilityRefs.stream().distinct().count() != capabilityRefs.size()) {
            throw new IllegalArgumentException("Invalid capabilities");
        }
        capabilityRefs = List.copyOf(capabilityRefs);
    }
}
