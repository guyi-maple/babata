package cc.guyimaple.project.babata.model;

/** 承载保存模型配置时提交的提供方和可选推理参数。 */
public record ProfileInput(Long providerId, String name, String modelName,
                           Double temperature, Integer maxTokens, Integer timeoutSeconds) {}
