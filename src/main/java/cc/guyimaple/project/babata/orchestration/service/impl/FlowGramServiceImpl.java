package cc.guyimaple.project.babata.orchestration.service.impl;

import cc.guyimaple.project.babata.task.domain.entity.TaskRunEntity;
import cc.guyimaple.project.babata.common.exception.TaskConflict;
import cc.guyimaple.project.babata.orchestration.planner.FlowGramDocument;
import cc.guyimaple.project.babata.orchestration.domain.repository.PlanDefinitionRepository;
import cc.guyimaple.project.babata.orchestration.domain.repository.PlanVersionRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRunRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskStepRepository;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import cc.guyimaple.project.babata.task.service.FlowGramService;
import cc.guyimaple.project.babata.task.service.PlanService;
import cc.guyimaple.project.babata.task.service.TaskRunService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

import static cc.guyimaple.project.babata.task.domain.enums.ExecutionState.*;
import static cc.guyimaple.project.babata.orchestration.planner.PlanCompiler.object;

/** 原生图以一次受审批的外部调用进入长期任务，报告和输出从账户内的持久步骤读取。 */
@Service
@RequiredArgsConstructor
public class FlowGramServiceImpl implements FlowGramService {
    private final OwnerContext owners;
    private final PlanService plans;
    private final PlanDefinitionRepository definitions;
    private final PlanVersionRepository versions;
    private final TaskRepository tasks;
    private final TaskRunRepository runs;
    private final TaskStepRepository steps;
    private final TaskRunService cancellation;
    private final FlowGramWorker worker;
    private final FlowGramDispatch dispatcher;
    private final FlowGramSubmission submission;

    /** 只有配置了本账户执行进程时才向其查询实际支持的执行器。 */
    @Override
    public Map<String, Object> info() {
        long owner = owners.currentId();
        return worker.enabled(owner) ? worker.request(owner, "/info", null) : Map.of("enabled", false);
    }

    /** 校验调用不派发节点，也不占用授权和运行编号。 */
    @Override
    public Map<String, Object> validate(long id, Integer revision, Map<String, Object> inputs) {
        long owner = owners.currentId();
        var body = object(plans.get("workflows", id, revision).get("body"));
        if (Integer.valueOf(1).equals(FlowGramDocument.plan(body).get("schemaVersion"))) {
            plans.validateGraph(body,inputs);
            return Map.of("valid",true,"errors",List.of());
        }
        return worker.request(owner, "/task/validate", Map.of("schema", submission.schema(body), "inputs", inputs));
    }

    /** 锁定工作流后检查幂等与重入，原子保存审批、冻结输入和首次检查点。 */
    @Override
    @Transactional
    public Map<String, Object> run(long id, int revision, String key, Map<String, Object> inputs) {
        long owner = owners.currentId();
        if (revision <= 0 || key.isBlank() || key.length() > 128) throw new IllegalArgumentException();
        var definition = definitions.findLockedByOwnerIdAndKindAndId(owner, "workflows", id).orElseThrow();
        var task = tasks.findLockedByOwnerIdAndId(owner, definition.getTaskId()).orElseThrow();
        var version = versions.findByOwnerIdAndDefinitionIdAndRevision(owner, id, revision).orElseThrow();
        var previous = runs.findByOwnerIdAndTaskIdAndTriggerKey(owner, task.getId(), "PLAN:" + key);
        if (Integer.valueOf(1).equals(FlowGramDocument.plan(version.getBody()).get("schemaVersion"))) {
            if (previous.isEmpty() && definition.getPublished()!=revision
                    || previous.isPresent() && !version.getId().toString().equals(previous.get().getVersionSnapshot().get("versionId")))
                throw new TaskConflict();
            return accepted(runs.findByOwnerIdAndId(owner,plans.invoke("workflows",id,key,inputs)).orElseThrow());
        }
        if (!worker.enabled(owner)) throw new AccessDeniedException("FlowGram disabled");
        var run = submission.submit(task, version, key, inputs, previous);
        return accepted(run);
    }

    private Map<String, Object> accepted(TaskRunEntity run) {
        var id = run.getId().toString();
        return Map.of("taskID", id, "runId", id, "statusUrl", "/api/v1/runs/" + id);
    }

    private TaskRunEntity owned(String id) {
        if (id == null || !id.matches("[1-9][0-9]{0,18}")) throw new IllegalArgumentException();
        return runs.findByOwnerIdAndId(owners.currentId(), Long.parseLong(id))
                .filter(r -> "flowgram".equals(r.getVersionSnapshot().get("kind"))).orElseThrow();
    }

    /** 即使执行进程离线，仍可查询最后一次确认的节点快照和平台状态。 */
    @Override
    @Transactional(readOnly = true)
    public Map<String, Object> report(String taskId) {
        var run = owned(taskId);
        var step = steps.findByOwnerIdAndRunIdAndPlanVersionAndLogicalStepId(run.getOwnerId(), run.getId(),
                run.getPlanVersion(), "flowgram").orElseThrow();
        var report = new LinkedHashMap<String, Object>();
        if (step.getOutput() != null) report.putAll(object(step.getOutput().get("report")));
        report.put("taskID", taskId);
        report.put("state", run.getState().name());
        report.put("reason", step.getReason());
        return report;
    }

    /** 仅在平台确认成功后才公开最终结构化输出。 */
    @Override
    @Transactional(readOnly = true)
    public Map<String, Object> result(String taskId) {
        var report = report(taskId);
        if (!"SUCCEEDED".equals(report.get("state"))) throw new NoSuchElementException();
        return object(report.get("outputs"));
    }

    /** 使用平台取消状态机撤回未消费的审批或登记外部取消。 */
    @Override
    public Map<String, Object> cancel(String taskId) {
        var run = owned(taskId);
        cancellation.cancel(run.getOwnerId(), run.getId());
        return Map.of("success", owned(taskId).getState() == CANCELLED);
    }

    /** 使用调度器独立线程对账，不在网络请求期间持有数据库锁。 */
    @Override
    public boolean poll() {
        return dispatcher.poll();
    }
}
