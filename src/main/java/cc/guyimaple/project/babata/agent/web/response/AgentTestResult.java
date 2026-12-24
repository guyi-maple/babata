package cc.guyimaple.project.babata.agent.web.response;

import cc.guyimaple.project.babata.common.domain.TokenUsage;
import com.fasterxml.jackson.annotation.JsonFormat;

import java.util.UUID;

/** 返回调试运行使用的版本、输出、运行标识和用量。 */
public record AgentTestResult(
        @JsonFormat(shape = JsonFormat.Shape.STRING) Long versionId,
        String output,
        UUID runId,
        TokenUsage usage) {}
