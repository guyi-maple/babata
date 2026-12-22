package cc.guyimaple.project.babata.domain;

import java.util.UUID;

public record RunEvent(UUID runId, long sequence, String type, String payload, TokenUsage usage) {}
