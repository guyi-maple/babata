package cc.guyimaple.project.babata.orchestration.service.impl;

import cc.guyimaple.project.babata.task.domain.enums.ExecutionState;
import cc.guyimaple.project.babata.task.domain.entity.CheckpointEntity;
import cc.guyimaple.project.babata.task.domain.entity.StepDependencyEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskRunEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskStepEntity;
import cc.guyimaple.project.babata.orchestration.planner.DynamicPlan;
import cc.guyimaple.project.babata.orchestration.planner.PlanCompiler;
import cc.guyimaple.project.babata.task.domain.repository.CheckpointRepository;
import cc.guyimaple.project.babata.task.domain.repository.StepDependencyRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRunRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskStepRepository;
import cc.guyimaple.project.babata.capability.service.CapabilityDispatcher;
import cc.guyimaple.project.babata.orchestration.service.GraphService;
import cc.guyimaple.project.babata.task.service.WaitService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

import static cc.guyimaple.project.babata.task.domain.enums.ExecutionState.*;
import static cc.guyimaple.project.babata.orchestration.planner.PlanCompiler.object;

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
        boolean dynamic = run.getVersionSnapshot().containsKey("dynamic");
        if (rows.values().stream().anyMatch(s -> s.getStatus() == FAILED
                && !(dynamic && s.getLogicalStepId().matches("v[1-4]_work_.+"))) || !Instant.now().isBefore(run.getDeadline())) {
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
        // 失去授权、预算耗尽或存在未决副作用时，等待持租分支收尾，禁止派发后续操作。
        if (rows.values().stream().anyMatch(s -> s.getStatus()==WAITING_EVENT && s.getReason()!=null
                && Set.of("RECONCILE","AUTHORIZATION_CHANGED","BUDGET_EXHAUSTED").contains(s.getReason()))) {
            if (rows.values().stream().noneMatch(s -> s.getStatus()==RUNNING)) run.setState(WAITING_EVENT);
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
        var extension = plan.stream().filter(n -> n.containsKey("scope") && !rows.containsKey(n.get("id")))
                .findFirst().map(n -> capabilities.extension(run.getOwnerId(),Long.parseLong((String)policy.get("grantId")),
                        Long.parseLong((String)policy.get("definitionId")),(int)policy.get("revision"),run.getId(),
                        (String)n.get("scope"),n.containsKey("file"))).orElse(null);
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
            if (dynamic && id.matches("v[1-4]_evaluate")) selected = true;
            if (dynamic && id.matches("v[1-4]_work_.+"))
                selected = parents.keySet().stream().allMatch(p -> rows.get(p).getStatus()==SUCCEEDED);
            if (!selected) {
                var skipped = add(run, rows, node, Map.of(), CANCELLED);
                skipped.setReason("NOT_SELECTED");
                checkpoint(run, skipped);
                continue;
            }
            if (!execute(run, rows, node, plan, extension)) return true;
        }
        // 所有活跃分支均处于等待状态时才挂起运行。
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
                            java.util.function.BiFunction<String, String, Map<String, Object>> extension) {
        var type = (String) node.get("type");
        if ("CALL".equals(type)) {
            try {
                var args = cc.guyimaple.project.babata.orchestration.planner.PlanBindings.materialize(node,
                        object(run.getVersionSnapshot().get("input")),rows);
                checkpoint(run,add(run,rows,node,args,QUEUED));
                return true;
            } catch (IllegalArgumentException | tools.jackson.core.JacksonException invalid) {
                return fail(run,rows,node,"INVALID_INPUT");
            }
        }
        var text = node.get("prompt") instanceof String prompt ? prompt : read(run, rows, (String) node.get("path"));
        if (text == null || text.length() > 32000 || (type.equals("WAIT_EVENT") && text.length() > 128)) {
            return fail(run, rows, node, "INVALID_INPUT");
        }
        var input = new HashMap<String, Object>();
        input.put("text", text);
        // 未携带可验证契约的历史步骤禁止自动改投。
        if (type.equals("TOOL") && (extension==null || !node.containsKey("scope"))) {
            var blocked = add(run,rows,node,input,WAITING_EVENT);
            blocked.setReason("AUTHORIZATION_CHANGED");
            checkpoint(run,blocked);
            run.setGraphReady(true);
            return false;
        }
        if (type.equals("TOOL") && node.containsKey("file")) {
            String job = UUID.randomUUID().toString();
            try {
                input.putAll(object(node.getOrDefault("options",Map.of())));
                input.putAll(extension.apply(job,(String)node.get("ref")));
            } catch (org.springframework.security.access.AccessDeniedException denied) {
                return fail(run,rows,node,"DENIED");
            }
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
                try {
                    output.putAll(extension.apply((String) node.get("id"), text));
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
        var source = rows.get(parts[1]);
        var output = source.getOutput();
        if ("capability".equals(source.getInput().get("kind"))) {
            var value = tools.jackson.databind.json.JsonMapper.builder().build().readTree((String)output.get("text"));
            return (parts.length==4 ? value.path(parts[3]) : value).asString(null);
        }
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
            // 评估器记录失败证据，不把已终止的失败行作为可执行依赖。
            if (run.getVersionSnapshot().containsKey("dynamic") && row.getLogicalStepId().matches("v[1-4]_evaluate") && rows.get(parent).getStatus()!=SUCCEEDED) continue;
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
