package cc.guyimaple.project.babata.orchestration.service.impl;

import cc.guyimaple.project.babata.capability.service.CapabilityDispatcher;
import cc.guyimaple.project.babata.domain.task.ExecutionState;
import cc.guyimaple.project.babata.orchestration.PlanCompiler;
import cc.guyimaple.project.babata.orchestration.DynamicPlan;
import cc.guyimaple.project.babata.orchestration.service.GraphService;
import cc.guyimaple.project.babata.task.domain.entity.*;
import cc.guyimaple.project.babata.task.domain.repository.*;
import cc.guyimaple.project.babata.task.service.WaitService;
import cc.guyimaple.project.babata.task.domain.entity.CheckpointEntity;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

import static cc.guyimaple.project.babata.domain.task.ExecutionState.*;
import static cc.guyimaple.project.babata.orchestration.PlanCompiler.object;

/** 只在数据库短事务中推进确定性节点，把模型请求留给持租执行器。 */
@Service
@RequiredArgsConstructor
public class GraphServiceImpl implements GraphService {
    private final TaskRunRepository runs;
    private final TaskStepRepository steps;
    private final StepDependencyRepository dependencies;
    private final CheckpointRepository checkpoints;
    private final WaitService waits;
    private final CapabilityDispatcher capabilities;

    /** 从持久化计划与分支结果重建进度，运行锁和逻辑步骤唯一键共同保护汇合。 */
    @Override
    @Transactional
    public boolean advance() {
        var run = runs.nextGraph().orElse(null);
        if (run == null) return false;
        run.setGraphReady(false);
        var rows = steps.findLockedByOwnerIdAndRunIdOrderById(run.getOwnerId(), run.getId()).stream()
                .collect(Collectors.toMap(TaskStepEntity::getLogicalStepId, Function.identity()));
        if (run.getState() == CANCEL_REQUESTED) {
            if (rows.values().stream().noneMatch(s -> s.getStatus() == CANCEL_REQUESTED)) run.setState(CANCELLED);
            return true;
        }
        run.setState(RUNNING);
        if (rows.values().stream().anyMatch(s -> s.getStatus() == FAILED) || !Instant.now().isBefore(run.getDeadline())) {
            // 失败后禁止继续派发新调用，保留已完成结果并等待有效租约收尾。
            for (var sibling : rows.values()) {
                if (sibling.getStatus() == QUEUED || sibling.getStatus() == RETRY_WAIT || sibling.getStatus() == WAITING_EVENT) {
                    sibling.setStatus(CANCELLED);
                    sibling.setReason("PLAN_STOPPED");
                    checkpoint(run, sibling);
                }
            }
            if (rows.values().stream().allMatch(this::finished)) run.setState(FAILED);
            return true;
        }
        var plan = ((List<?>) run.getVersionSnapshot().get("plan")).stream().map(PlanCompiler::object).toList();
        if (run.getVersionSnapshot().containsKey("dynamic")) {
            try {
                plan = DynamicPlan.build(run.getVersionSnapshot(),rows);
                // 历史版本保持原样，新轮次只在首次创建时增加版本。
                if (!rows.containsKey(plan.getLast().get("id")) && plan.getLast().get("id").toString().endsWith("_planner")
                        && !rows.isEmpty()) run.setPlanVersion(run.getPlanVersion()+1);
            } catch (IllegalArgumentException | IllegalStateException | tools.jackson.core.JacksonException invalid) {
                fail(run,rows,Map.of("id","evaluation","type","EVALUATOR","parents",Map.of()),
                        invalid instanceof IllegalStateException ? "EVALUATION_FAILED" : "INVALID_PLAN");
                run.setState(FAILED);
                run.setGraphReady(false);
                return true;
            }
        }
        var policy = object(run.getVersionSnapshot().get("policy"));
        var transcribe = plan.stream().anyMatch(n -> "asr.transcribe@1".equals(n.get("ref"))
                && !rows.containsKey(n.get("id"))) ? capabilities.transcriber(run.getOwnerId(),
                Long.parseLong((String) policy.get("grantId")), Long.parseLong((String) policy.get("definitionId")),
                Math.toIntExact(run.getPlanVersion()), run.getId()) : null;
        var render = plan.stream().anyMatch(n -> PlanCompiler.FILES.containsKey(n.getOrDefault("ref",""))
                && !rows.containsKey(n.get("id"))) ? capabilities.renderer(run.getOwnerId(),
                Long.parseLong((String)policy.get("grantId")),Long.parseLong((String)policy.get("definitionId")),
                (int)policy.get("revision"),run.getId()) : null;
        for (var node : plan) {
            var id = (String) node.get("id");
            if (rows.containsKey(id)) continue;
            var parents = object(node.get("parents"));
            if (!parents.keySet().stream().map(rows::get).allMatch(this::finished)) continue;
            var selected = parents.isEmpty() || parents.entrySet().stream().anyMatch(edge -> {
                var parent = rows.get(edge.getKey());
                return parent.getStatus() == SUCCEEDED && ("".equals(edge.getValue())
                        || edge.getValue().equals(parent.getOutput().get("text")));
            });
            if (!selected) {
                var skipped = add(run, rows, node, Map.of(), CANCELLED);
                skipped.setReason("NOT_SELECTED");
                checkpoint(run, skipped);
                continue;
            }
            if (!execute(run, rows, node, plan, transcribe, render)) return true;
        }
        // 所有活跃分支都在等待渲染时才挂起整个运行，保留并行 Agent 的领取资格。
        if (rows.values().stream().anyMatch(s -> s.getStatus()==WAITING_EVENT)
                && rows.values().stream().allMatch(s -> finished(s) || s.getStatus()==WAITING_EVENT))
            run.setState(WAITING_EVENT);
        var exit = rows.get(plan.getLast().get("id"));
        if (exit != null && exit.getStatus() == SUCCEEDED) run.setState(SUCCEEDED);
        return true;
    }

    private boolean finished(TaskStepEntity row) {
        return row != null && Set.of(SUCCEEDED, FAILED, CANCELLED).contains(row.getStatus());
    }

    private boolean execute(TaskRunEntity run, Map<String, TaskStepEntity> rows, Map<String, Object> node,
                            List<Map<String, Object>> plan,
                            java.util.function.BiFunction<String, String, Map<String, Object>> transcribe,
                            java.util.function.BiPredicate<String,String> render) {
        var type = (String) node.get("type");
        var text = node.get("prompt") instanceof String prompt ? prompt : read(run, rows, (String) node.get("path"));
        if (text == null || text.length() > 32000 || (type.equals("WAIT_EVENT") && text.length() > 128)) {
            return fail(run, rows, node, "INVALID_INPUT");
        }
        var input = new HashMap<String, Object>();
        input.put("text", text);
        if (type.equals("TOOL") && PlanCompiler.FILES.containsKey(node.get("ref"))) {
            String job = UUID.randomUUID().toString();
            if (!render.test(job,(String)node.get("ref"))) return fail(run,rows,node,"DENIED");
            input.put("jobId",job);
            input.put("targetHeightMm",node.getOrDefault("targetHeightMm",160));
            checkpoint(run,add(run,rows,node,input,WAITING_EVENT));
            return true;
        }
        if (type.equals("AGENT")) {
            String ref = node.get("ref").toString();
            if (ref.startsWith("agent-connector:")) {
                input.put("agentConnectorId", ref.substring("agent-connector:".length(), ref.indexOf('@')));
            } else input.put("agentVersionId", ref.split("@")[1]);
            input.put("model", node.get("model"));
            checkpoint(run, add(run, rows, node, input, QUEUED));
            return true;
        }
        if (type.equals("WAIT_EVENT") || type.equals("APPROVAL")) {
            boolean approval = type.equals("APPROVAL");
            if (!approval) {
                // 没有剩余汇合名额时，确认节点自身交付已完成的成果。
                if ("result".equals(node.get("id")) && node.containsKey("confirmedOutput"))
                    input.put("confirmedOutput", node.get("confirmedOutput"));
                input.put("waitType", node.get("ref"));
                input.put("correlation", text);
            }
            run.setState(approval ? WAITING_USER : WAITING_EVENT);
            var step = add(run, rows, node, input, run.getState());
            if (approval) {
                // 发布节点使用同一份不可变输入，唯一入口为审批网关，不参与 Agent 领取。
                var publish = plan.getLast();
                var pending = add(run, rows, publish, Map.copyOf(input), QUEUED);
                pending.setReason("APPROVAL_REQUIRED");
                checkpoint(run, pending);
            }
            waits.register(run, step);
            checkpoint(run, step);
            return false;
        }
        var output = new HashMap<String, Object>();
        switch (type) {
            case "TOOL" -> {
                if (!"asr.transcribe@1".equals(node.get("ref"))) throw new IllegalStateException();
                try {
                    output.putAll(transcribe.apply((String) node.get("id"), text));
                } catch (org.springframework.security.access.AccessDeniedException denied) {
                    return fail(run, rows, node, "DENIED");
                }
            }
            case "CONDITION" -> output.put("text", Boolean.toString(text.equals(node.get("equals"))));
            case "PARALLEL" -> output.put("text", "");
            case "JOIN" -> {
                var branches = new TreeMap<String, String>();
                for (var key : object(node.get("parents")).keySet()) {
                    var row = rows.get(key);
                    if (row.getStatus() == SUCCEEDED) branches.put(key, (String) row.getOutput().get("text"));
                }
                output.put("branches", branches);
                output.put("text", tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(branches));
            }
            default -> throw new IllegalStateException();
        }
        var step = add(run, rows, node, input, SUCCEEDED);
        step.setOutput(output);
        checkpoint(run, step);
        return true;
    }

    private boolean fail(TaskRunEntity run, Map<String, TaskStepEntity> rows, Map<String, Object> node, String reason) {
        var failed = add(run, rows, node, Map.of(), FAILED);
        failed.setReason(reason);
        checkpoint(run, failed);
        run.setGraphReady(true);
        return false;
    }

    private String read(TaskRunEntity run, Map<String, TaskStepEntity> rows, String path) {
        if (path == null) return "";
        var parts = path.split("\\.");
        if (parts[0].equals("input")) return (String) object(run.getVersionSnapshot().get("input")).get(parts[1]);
        var output = rows.get(parts[1]).getOutput();
        return output == null ? null : (String) output.get(parts.length == 4 ? parts[3] : "text");
    }

    private TaskStepEntity add(TaskRunEntity run, Map<String, TaskStepEntity> rows, Map<String, Object> node,
                               Map<String, Object> input, ExecutionState state) {
        var row = new TaskStepEntity();
        row.setRunId(run.getId());
        row.setOwnerId(run.getOwnerId());
        row.setLogicalStepId((String) node.get("id"));
        row.setPlanVersion(run.getPlanVersion());
        row.setExecutorRef((String) node.getOrDefault("ref", node.get("type")));
        row.setStatus(state);
        row.setDueAt(Instant.now());
        row.setInput(input);
        steps.save(row);
        rows.put(row.getLogicalStepId(), row);
        for (var parent : object(node.get("parents")).keySet()) {
            var link = new StepDependencyEntity();
            link.setOwnerId(run.getOwnerId());
            link.setRunId(run.getId());
            link.setStepId(row.getId());
            link.setPredecessorId(rows.get(parent).getId());
            dependencies.save(link);
        }
        return row;
    }

    private void checkpoint(TaskRunEntity run, TaskStepEntity step) {
        checkpoints.save(CheckpointEntity.snapshot(run, step));
    }
}
