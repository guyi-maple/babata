package cc.guyimaple.project.babata.agent.web.response;

import cc.guyimaple.project.babata.agent.web.request.AgentDraft;
import cc.guyimaple.project.babata.agent.domain.enums.AgentKind;
import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.Instant;

/** 对外展示不可变版本快照及其发布时间。 */
public record PublishedAgent(
        @JsonFormat(shape = JsonFormat.Shape.STRING) Long id,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Long agentId,
        int versionNo,
        AgentKind kind,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Long modelRevisionId,
        AgentDraft configuration,
        Instant publishedAt) {}
