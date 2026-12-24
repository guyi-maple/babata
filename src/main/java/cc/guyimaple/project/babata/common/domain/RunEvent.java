package cc.guyimaple.project.babata.common.domain;

import java.util.UUID;

/** 描述运行中带序号的事件、负载及可选模型用量。 */
public record RunEvent(UUID runId, long sequence, String type, String payload, TokenUsage usage) {}
