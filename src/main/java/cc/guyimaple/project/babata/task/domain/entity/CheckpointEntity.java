package cc.guyimaple.project.babata.task.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.Instant;

/** 映射 checkpoint 表，保存运行检查点与框架状态引用。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "checkpoint")
public class CheckpointEntity extends SuperEntity {
    private Long ownerId;
    private String frameworkState;
    private String inputRef;
    private String outputRef;
    private String reason;
    private long planVersion = 1;
    // 空值表示本次运行未设置 Token 总额限制。
    private Long tokenBudget;
    private long reservedTokens;
    private long usedTokens;
    private Long runId;
    private Long stepId;
    private Integer attemptNo;
    private String frameworkKey;
    private String payloadRef;
    private Instant committedAt;

    /** 记录图节点和单步任务共用的输入输出引用及预算位置。 */
    public static CheckpointEntity snapshot(TaskRunEntity run, TaskStepEntity step) {
        var row = new CheckpointEntity();
        row.setOwnerId(run.getOwnerId());
        row.setRunId(run.getId());
        row.setStepId(step.getId());
        row.setPlanVersion(run.getPlanVersion());
        if (step.getAttemptNo() > 0) row.setAttemptNo(step.getAttemptNo());
        // 未完成的步骤只记录局部输出，恢复时仍可定位原始输入。
        String ref = "step:" + step.getId();
        row.setInputRef(ref + ":input");
        if (step.getOutput() != null) row.setOutputRef(ref + ":output");
        else if (step.getPartialText() != null) row.setOutputRef(ref + ":partial");
        row.setPayloadRef(row.getOutputRef() == null ? row.getInputRef() : row.getOutputRef());
        row.setReason(step.getReason());
        row.setTokenBudget(run.getTokenBudget());
        row.setReservedTokens(run.getReservedTokens());
        row.setUsedTokens(run.getUsedTokens());
        row.setCommittedAt(Instant.now());
        return row;
    }
}
