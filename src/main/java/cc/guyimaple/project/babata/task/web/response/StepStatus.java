package cc.guyimaple.project.babata.task.web.response;

import cc.guyimaple.project.babata.task.domain.enums.ExecutionState;

import java.time.Instant;

/** 步骤进度，区分未确认文本和最终结果，不公开模型配置、凭据或框架状态。 */
public record StepStatus(String stepId, String logicalStepId, ExecutionState state, int attemptNo,
                         String reason, Instant retryAt, String partialText, String text, java.util.List<StepAttachment> attachments) {}
