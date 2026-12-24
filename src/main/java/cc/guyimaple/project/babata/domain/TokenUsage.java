package cc.guyimaple.project.babata.domain;

/** 保存模型报告的提示、生成和总令牌数。 */
public record TokenUsage(Integer promptTokens, Integer completionTokens, Integer totalTokens) {}
