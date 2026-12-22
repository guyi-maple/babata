package cc.guyimaple.project.babata.model;

import java.util.UUID;

/** 展示模型和提供方关联、推理参数与启用状态。 */
public record ModelProfile(UUID id, UUID providerId, String name, String modelName,
                           Double temperature, Integer maxTokens, int timeoutSeconds, boolean enabled) {}
