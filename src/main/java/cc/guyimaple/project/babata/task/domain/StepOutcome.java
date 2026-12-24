package cc.guyimaple.project.babata.task.domain;

import cc.guyimaple.project.babata.task.domain.enums.ExecutionState;
import cc.guyimaple.project.babata.common.domain.TokenUsage;

/** 返回单步聊天执行的文本、用量或脱敏失败原因，持久化由持租方负责。 */
public record StepOutcome(ExecutionState state, String text, TokenUsage usage, String reason) {
    /** 执行器只报告成功或失败，取消和丢失租约由调度器判定。 */
    public StepOutcome {
        if (state != ExecutionState.SUCCEEDED && state != ExecutionState.FAILED) {
            throw new IllegalArgumentException("Invalid agent outcome");
        }
    }
}
