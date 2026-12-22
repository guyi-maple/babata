package cc.guyimaple.project.babata.model;

import java.util.UUID;

/** 承载创建模型配置时提交的提供方和可选推理参数。 */
public record ProfileInput(UUID providerId, String name, String modelName,
                           Double temperature, Integer maxTokens, Integer timeoutSeconds) {}
