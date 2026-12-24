package cc.guyimaple.project.babata.orchestration.service.impl;

import cc.guyimaple.project.babata.task.domain.enums.TaskState;
import cc.guyimaple.project.babata.orchestration.domain.entity.PlanVersionEntity;
import cc.guyimaple.project.babata.task.domain.entity.CheckpointEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskRunEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskStepEntity;
import cc.guyimaple.project.babata.common.exception.TaskConflict;
import cc.guyimaple.project.babata.task.domain.repository.CheckpointRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRunRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskStepRepository;
import cc.guyimaple.project.babata.task.service.WaitService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.*;

import static cc.guyimaple.project.babata.task.domain.enums.ExecutionState.*;
import static cc.guyimaple.project.babata.orchestration.planner.PlanCompiler.object;

/** 在调用方已锁定定义和长期任务的事务内，统一处理最新版本与指定版本的提交。 */
@Component
@RequiredArgsConstructor
final class FlowGramSubmission {
    private final TaskRunRepository runs;
    private final TaskStepRepository steps;
    private final CheckpointRepository checkpoints;
    private final WaitService waits;
    private final FlowGramApproval approvals;
    private final FlowGramWorker worker;
    private final Clock clock;
    private final ObjectMapper json;

    String schema(Map<String, Object> body) {
        if (!Integer.valueOf(2).equals(body.get("schemaVersion"))) throw new IllegalArgumentException();
        if (cc.guyimaple.project.babata.orchestration.planner.FlowGramDocument.plan(body)!=body)
            throw new IllegalArgumentException();
        // 固定布局的分支语义由注册表决定，只接受显式附带的可执行图。
        return json.writeValueAsString(object(body.get("free".equals(body.get("layout")) ? "document" : "execution")));
    }

    TaskRunEntity submit(TaskEntity task, PlanVersionEntity version, String key, Map<String, Object> inputs,
                         Optional<TaskRunEntity> previous) {
        long owner = task.getOwnerId();
        long id = version.getDefinitionId();
        int revision = version.getRevision();
        if (!worker.enabled(owner)) throw new AccessDeniedException("FlowGram disabled");
        var payload = Map.of("schema", schema(version.getBody()), "inputs", inputs);
        // 幂等摘要包含版本和嵌套输入，避免 JSON 属性顺序影响重放。
        var bytes = json.writer().with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .writeValueAsBytes(Map.of("revision", revision, "inputs", inputs));
        String digest;
        try {
            digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
        if (previous.isPresent()) {
            if (!digest.equals(previous.get().getRequestHash())) throw new TaskConflict();
            return previous.get();
        }
        if (task.getState() != TaskState.ACTIVE || runs.findFirstByOwnerIdAndTaskIdAndStateNotIn(
                owner, task.getId(), Set.of(SUCCEEDED, FAILED, CANCELLED)).isPresent()) throw new TaskConflict();
        if (json.writeValueAsBytes(payload).length > 4_000_000) throw new IllegalArgumentException();
        var run = new TaskRunEntity();
        run.setTaskId(task.getId());
        run.setOwnerId(owner);
        run.setState(WAITING_USER);
        run.setPlanVersion(revision);
        run.setTriggerKey("PLAN:" + key);
        run.setRequestHash(digest);
        run.setDeadline(clock.instant().plusSeconds(3600));
        var grant = approvals.reserve(owner, id, revision, run.getDeadline());
        var policy = Map.of("mode", "FLOWGRAM", "target", "flowgram." + id + "@" + revision,
                "grantId", Long.toString(grant));
        run.setVersionSnapshot(Map.of("kind", "flowgram", "versionId", version.getId().toString(),
                "approvalKind", FlowGramApproval.SCOPE, "policy", policy, "exit", "flowgram"));
        runs.save(run);

        // 审批原文同时作为唯一执行载荷，提交后数据库触发器禁止改写。
        var step = new TaskStepEntity();
        step.setOwnerId(owner);
        step.setRunId(run.getId());
        step.setPlanVersion(revision);
        step.setLogicalStepId("flowgram");
        step.setExecutorRef(FlowGramApproval.SCOPE);
        step.setInput(Map.of("text", json.writeValueAsString(payload)));
        step.setStatus(WAITING_USER);
        step.setDueAt(clock.instant());
        steps.save(step);
        waits.register(run, step);
        checkpoints.save(CheckpointEntity.snapshot(run, step));
        return run;
    }
}
