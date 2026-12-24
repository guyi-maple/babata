package cc.guyimaple.project.babata.orchestration.service.impl;

import cc.guyimaple.project.babata.task.domain.dto.SchedulerLimits;
import cc.guyimaple.project.babata.task.domain.entity.CheckpointEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskRunEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskStepEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskWaitEntity;
import cc.guyimaple.project.babata.task.domain.repository.CheckpointRepository;
import cc.guyimaple.project.babata.task.domain.repository.SchedulerGateRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRunRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskStepRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskWaitRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.*;

import static cc.guyimaple.project.babata.task.domain.enums.ExecutionState.*;

/** 用到期时间和围栏令牌协调多实例，外部进程按持久运行号去重。 */
@Component
@RequiredArgsConstructor
final class FlowGramDispatch {
    private final SchedulerGateRepository gate;
    private final SchedulerLimits limits;
    private final TaskStepRepository steps;
    private final TaskRunRepository runs;
    private final TaskWaitRepository waits;
    private final CheckpointRepository checkpoints;
    private final FlowGramApproval approvals;
    private final FlowGramWorker worker;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final Clock clock;

    boolean poll() {
        // 在加锁事务外找候选，避免并发领取时从一级缓存读到过期的步骤。
        var candidate = steps.findFirstByExecutorRefAndReasonInAndDueAtLessThanEqualOrderByDueAtAscIdAsc(
                FlowGramApproval.SCOPE, List.of("FLOWGRAM", "CANCELLED"), clock.instant()).orElse(null);
        if (candidate == null) return false;
        var job = transactions.execute(tx -> claim(candidate));
        if (job == null) return false;
        Map<String, Object> response;
        try {
            response = worker.request(job.owner(), "/task/sync", job.request());
        } catch (IllegalArgumentException invalid) {
            response = Map.of("status", "invalid");
        } catch (ResponseStatusException | AccessDeniedException | NoSuchElementException unavailable) {
            // 响应丢失不代表执行失败，使用同一个调用键重新对账。
            response = Map.of("status", "unavailable");
        }
        var result = response;
        transactions.executeWithoutResult(tx -> complete(job, result));
        return true;
    }

    private FlowGramClaim claim(TaskStepEntity candidate) {
        // 与 Agent 领取使用同一个门锁，避免两个调度器同时占用最后一个名额。
        gate.findLockedById(1L).orElseThrow();
        long owner = candidate.getOwnerId();
        long id = candidate.getRunId();
        var wait = waits.findLockedByOwnerIdAndRunIdAndPhaseIn(owner, id, List.of("FLOWGRAM", "CANCELLED")).orElse(null);
        if (wait == null) return null;
        var run = runs.findLockedByOwnerIdAndId(owner, id).orElseThrow();
        var step = steps.findLockedByOwnerIdAndRunIdOrderById(owner, id).getFirst();
        if (step.getDueAt().isAfter(clock.instant()) || !step.getId().equals(wait.getStepId())
                || !Objects.equals(step.getReason(), wait.getPhase())) return null;
        if (wait.getConsumedAt() == null) {
            // 审批前取消，执行进程从未接触该请求。
            step.setReason("NOT_DISPATCHED");
            return null;
        }
        String stop = stopReason(run, wait);
        if (stop == null && step.getLeaseUntil() == null) {
            var active = steps.findByLeaseUntilAfter(clock.instant());
            if (active.size() >= limits.global()
                    || active.stream().filter(s -> s.getOwnerId() == owner).count() >= limits.owner()) {
                step.setDueAt(clock.instant().plusSeconds(1));
                return null;
            }
            // 外部请求可能已发出但尚未回执，整个对账期保留并发名额。
            step.setLeaseOwner("flowgram");
            step.setLeaseUntil(run.getDeadline());
        }
        var request = new HashMap<String, Object>();
        request.put("runId", Long.toString(id));
        request.put("deadline", run.getDeadline().toEpochMilli());
        if (stop == null && step.getOutput() != null) {
            // 已确认接收后只查状态，即便执行目录意外丢失也不再次派发。
            request.put("query", true);
        } else if (stop == null) {
            request.putAll(json.readValue((String) step.getInput().get("text"), new TypeReference<Map<String, Object>>() {}));
        } else {
            request.put("cancel", true);
        }
        step.setFenceToken(step.getFenceToken() + 1);
        step.setDueAt(clock.instant().plusSeconds(20));
        return new FlowGramClaim(owner, id, step.getFenceToken(), request, stop);
    }

    private String stopReason(TaskRunEntity run, TaskWaitEntity wait) {
        if (run.getState() == CANCELLED) return "CANCELLED";
        if (!clock.instant().isBefore(run.getDeadline())) return "EXPIRED";
        if (run.getState() != WAITING_EVENT || !"APPROVED".equals(wait.getDecision())
                || !run.getOwnerId().equals(wait.getActorId()) || !approvals.allowed(wait, 1)) return "DENIED";
        return null;
    }

    private void complete(FlowGramClaim job, Map<String, Object> reply) {
        var wait = waits.findLockedByOwnerIdAndRunIdAndPhaseIn(job.owner(), job.run(),
                List.of("FLOWGRAM", "CANCELLED")).orElse(null);
        if (wait == null) return;
        var run = runs.findLockedByOwnerIdAndId(job.owner(), job.run()).orElseThrow();
        var step = steps.findLockedByOwnerIdAndRunIdOrderById(job.owner(), job.run()).getFirst();
        if (step.getFenceToken() != job.fence()) return;
        var status = Objects.toString(reply.get("status"), "invalid");
        step.setDueAt(clock.instant().plusSeconds("unavailable".equals(status) ? 5 : 1));
        // 领取后发生取消或撤权时先补发停止命令，绝不接纳迟到的成功回执。
        var stop = stopReason(run, wait);
        if (stop != null && job.stop() == null) return;
        if (run.getState() == CANCELLED) {
            if (!"unavailable".equals(status) || !clock.instant().isBefore(run.getDeadline())) {
                step.setLeaseOwner(null);
                step.setLeaseUntil(null);
                step.setReason("cancelled".equals(status) ? "CANCEL_CONFIRMED" : "CANCEL_UNCONFIRMED");
            }
            return;
        }
        if (stop == null && "processing".equals(status) && step.getOutput() == null) {
            step.setOutput(Map.of("report", Map.of()));
        }
        if (stop == null && reply.get("report") instanceof Map<?, ?> report) {
            step.setOutput(Map.of("report", report));
        }
        if (stop == null && Set.of("processing", "unavailable").contains(status)) return;
        if (stop != null && "unavailable".equals(status) && clock.instant().isBefore(run.getDeadline())
                && worker.enabled(job.owner())) return;
        boolean ok = stop == null && "succeeded".equals(status) && reply.get("report") instanceof Map<?, ?> report
                && report.get("outputs") instanceof Map<?, ?>;
        var state = ok ? SUCCEEDED : FAILED;
        if (ok) {
            // 外部等待结束后通过状态机规定的领取路径提交成功。
            run.setState(QUEUED);
            step.setStatus(QUEUED);
            run.setState(RUNNING);
            step.setStatus(RUNNING);
        }
        step.setLeaseOwner(null);
        step.setLeaseUntil(null);
        run.setState(state);
        step.setStatus(state);
        step.setReason(ok ? null : stop != null ? stop : "FLOWGRAM_" + status.toUpperCase(Locale.ROOT));
        wait.setPhase(state.name());
        checkpoints.save(CheckpointEntity.snapshot(run, step));
    }
}
