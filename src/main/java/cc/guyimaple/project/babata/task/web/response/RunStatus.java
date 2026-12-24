package cc.guyimaple.project.babata.task.web.response;

import cc.guyimaple.project.babata.task.domain.enums.ExecutionState;

/** 运行级进度和预算，预算为空时不限额，只有成功后才公开确认文本。 */
public record RunStatus(String runId, String taskId, ExecutionState state, String text,
                        Long tokenBudget, long reservedTokens, long usedTokens, java.time.Instant deadline,
                        long planVersion, String kind, String agentVersionId, boolean write, boolean retryable) {}
