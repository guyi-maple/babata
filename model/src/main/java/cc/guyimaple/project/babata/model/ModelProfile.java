package cc.guyimaple.project.babata.model;

import com.fasterxml.jackson.annotation.JsonFormat;

/** 展示模型和提供方关联、推理参数与启用状态。 */
public record ModelProfile(
        @JsonFormat(shape = JsonFormat.Shape.STRING) Long id,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Long providerId,
        String name,
        String modelName,
        Double temperature,
        Integer maxTokens,
        int timeoutSeconds,
        boolean enabled) {}
