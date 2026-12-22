package cc.guyimaple.project.babata.domain.task;

/** 运行级进度和预算，只有成功后才公开确认文本。 */
public record RunStatus(String runId, String taskId, ExecutionState state, String text,
                        long tokenBudget, long reservedTokens, long usedTokens) {}
