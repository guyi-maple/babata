package cc.guyimaple.project.babata.dto.agent;

import cc.guyimaple.project.babata.domain.AgentKind;
import com.fasterxml.jackson.annotation.JsonFormat;

/** 汇总智能体基本信息、当前版本、修订号及草稿状态。 */
public record AgentDefinition(
        @JsonFormat(shape = JsonFormat.Shape.STRING) Long id,
        String name,
        String description,
        AgentKind kind,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Long currentVersionId,
        long version,
        boolean hasDraft) {}
