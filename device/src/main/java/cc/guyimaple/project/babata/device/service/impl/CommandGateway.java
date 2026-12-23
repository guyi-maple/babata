package cc.guyimaple.project.babata.device.service.impl;

import cc.guyimaple.project.babata.common.domain.entity.PermissionGrantEntity;
import cc.guyimaple.project.babata.common.domain.repository.PermissionGrantRepository;
import cc.guyimaple.project.babata.device.domain.entity.*;
import cc.guyimaple.project.babata.device.domain.repository.*;
import cc.guyimaple.project.babata.domain.task.*;
import cc.guyimaple.project.babata.task.domain.entity.*;
import cc.guyimaple.project.babata.task.domain.repository.*;
import cc.guyimaple.project.babata.task.service.ExternalApproval;
import cc.guyimaple.project.babata.task.service.impl.ExecutionJournalImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.time.*;
import java.util.*;

import static cc.guyimaple.project.babata.domain.task.ExecutionState.*;

/** 在调用者事务中校验固定能力、预约命令、归并进度并持久化唯一结果。 */
@Service
@RequiredArgsConstructor
public class CommandGateway implements ExternalApproval {
    static final String AUDIO = "meeting.record@1";
    static final String LOCAL = "android.local";
    private final MeetingRecordRepository meetings;
    static final String SCOPE = "browser.recruitment.mock@1";
    static final String ORIGIN = "https://recruitment.invalid";
    static final List<String> ACTIVE = List.of("QUEUED","SENT","ACKED","RUNNING","TAKEOVER","UNKNOWN_EFFECT");
    private final DeviceCapabilityRepository caps;
    private final DeviceCommandRepository commands;
    private final PermissionGrantRepository grants;
    private final TaskRunRepository runs;
    private final TaskStepRepository steps;
    private final TaskWaitRepository waits;
    private final TaskRepository tasks;
    private final InboxRepository inbox;
    private final CheckpointRepository checkpoints;
    private final RecruitmentPlanRepository plans;
    private final RecruitmentItemRepository items;
    private final MockRecruitment provider;
    private final Clock clock;

    boolean valid(PermissionGrantEntity g, Long device) {
        return valid(g, device, SCOPE);
    }

    boolean valid(PermissionGrantEntity g, Long device, String scope) {
        boolean audio = AUDIO.equals(scope);
        return g.getResourceId().equals(device) && scope.equals(g.getScope())
                && (audio ? LOCAL : ORIGIN).equals(g.getOrigin())
                && (audio ? "private" : "synthetic").equals(g.getDataScope()) && "REQUIRED".equals(g.getApprovalMode())
                && g.getRevokedAt() == null && clock.instant().isBefore(g.getExpiresAt()) && g.getUsedCalls() < g.getMaxCalls();
    }

    PermissionGrantEntity authorize(long owner, long device) {
        return authorize(owner, device, SCOPE);
    }

    PermissionGrantEntity authorize(long owner, long device, String scope) {
        var cap = caps.findByOwnerIdAndDeviceId(owner, device).filter(DeviceCapabilityEntity::isDeclared)
                .filter(c -> c.getGrantId() != null).orElseThrow(TaskConflict::new);
        return grants.findLockedByOwnerIdAndId(owner, cap.getGrantId()).filter(g -> valid(g, device, scope))
                .orElseThrow(TaskConflict::new);
    }

    /** 只接受本地模拟招聘写入，不处理其他来源的审批。 */
    public boolean supports(String kind) { return SCOPE.equals(kind); }

    /** 核对投递任务、会话原文及设备授权，防止批准后切换收件人。 */
    public boolean permitted(TaskWaitEntity wait) {
        var owner = wait.getOwnerId();
        var item = items.findByOwnerIdAndRunId(owner, wait.getRunId()).orElse(null);
        if (item == null || !"PENDING".equals(item.getStatus())) return false;
        var plan = plans.findLockedByOwnerIdAndTaskId(owner, item.getTaskId()).orElseThrow();
        var step = steps.findByOwnerIdAndRunIdOrderById(owner, wait.getRunId()).getFirst();
        return !plan.isStopped() && clock.instant().isBefore(plan.getStopAt())
                && tasks.findByOwnerIdAndId(owner, plan.getTaskId()).orElseThrow().getState() == TaskState.ACTIVE
                && wait.getCorrelation().equals(MockRecruitment.target(item, plan))
                && step.getInput().get("text").equals(item.getDraft())
                && grants.findById(wait.getGrantId()).filter(g -> g.getOwnerId().equals(owner) && valid(g, plan.getDeviceId())).isPresent();
    }

    /** 审批消费后只写队列，网络投递必须在提交后进行。 */
    public void enqueue(TaskWaitEntity wait) {
        var owner = wait.getOwnerId();
        var item = items.findByOwnerIdAndRunId(owner, wait.getRunId()).orElseThrow();
        var plan = plans.findLockedByOwnerIdAndTaskId(owner, item.getTaskId()).orElseThrow();
        var run = runs.findByOwnerIdAndId(owner, wait.getRunId()).orElseThrow();
        queue(plan, run, wait.getGrantId(), "send", Map.of("text", item.getDraft(),
                "scenario", plan.getOptions().get("scenario"), "target", wait.getCorrelation(), "businessKey", item.getId().toString()));
    }

    /** 拒绝或超期后保留草稿，解除同一会话的待审批互斥。 */
    public void release(TaskWaitEntity wait) {
        items.findByOwnerIdAndRunId(wait.getOwnerId(),wait.getRunId()).ifPresent(i -> i.setStatus("DRAFT"));
    }

    /** 审计中只统计已经收到模拟站点确认的写入。 */
    public Map<String, Object> receipt(TaskWaitEntity wait) {
        return commands.findByOwnerIdAndRunId(wait.getOwnerId(), wait.getRunId())
                .map(c -> Map.<String, Object>of("calls", "SUCCEEDED".equals(c.getState()) ? 1 : 0,
                        "result", c.getState())).orElse(Map.of());
    }

    void queue(RecruitmentPlanEntity p, TaskRunEntity run, long grant, String kind, Map<String, Object> payload) {
        queue(p.getDeviceId(), run, grant, kind, payload);
    }

    void queue(Long device, TaskRunEntity run, long grant, String kind, Map<String, Object> payload) {
        var c = new DeviceCommandEntity();
        c.setOwnerId(run.getOwnerId());
        c.setTaskId(run.getTaskId());
        c.setDeviceId(device);
        c.setRunId(run.getId());
        c.setInvocationId(run.getId());
        c.setGrantId(grant);
        c.setKind(kind);
        c.setState("QUEUED");
        c.setDeadline(run.getDeadline());
        c.setFence(0L);
        c.setPayload(payload);
        commands.save(c);
    }

    boolean allowed(DeviceCommandEntity c, DeviceEntity d) {
        var owner = c.getOwnerId();
        var grant = grants.findLockedByOwnerIdAndId(owner, c.getGrantId()).orElseThrow();
        boolean audio = "record".equals(c.getKind());
        // 本次调用已预留一个额度，最后一次合法调用也允许完成。
        return !d.isRevoked() && grant.getRevokedAt() == null && clock.instant().isBefore(grant.getExpiresAt())
                && grant.getResourceId().equals(c.getDeviceId()) && grant.getScope().equals(audio ? AUDIO : SCOPE)
                && (audio ? LOCAL : ORIGIN).equals(grant.getOrigin()) && (audio ? "private" : "synthetic").equals(grant.getDataScope())
                && grant.getUsedCalls() <= grant.getMaxCalls()
                && caps.findByOwnerIdAndDeviceId(owner, c.getDeviceId())
                    .filter(cap -> cap.isDeclared() && c.getGrantId().equals(cap.getGrantId())).isPresent()
                && tasks.findByOwnerIdAndId(owner,c.getTaskId()).filter(t -> t.getState() != TaskState.CANCELLED
                    && d.getTag().equals(t.getPolicySnapshot().get("deviceTag"))).isPresent()
                && runs.findByOwnerIdAndId(owner,c.getRunId()).orElseThrow().getState() == WAITING_EVENT
                && clock.instant().isBefore(c.getDeadline());
    }

    Map<String, Object> next(DeviceEntity d) {
        var c = commands.findFirstByDeviceIdAndStateInOrderById(d.getId(), ACTIVE).orElse(null);
        if (c == null) return Map.of();
        if (!allowed(c,d)) {
            abort(c);
            return Map.of("type","CANCEL","commandId",c.getId().toString());
        }
        if (d.getSessionId().equals(c.getConnection())) return Map.of();
        // 重连时不重复执行已派发的写请求，只查询原始业务键的回执。
        boolean query = !"QUEUED".equals(c.getState()) && "send".equals(c.getKind());
        c.setConnection(d.getSessionId());
        c.setFence(c.getFence()+1);
        c.setState(query ? "UNKNOWN_EFFECT" : "SENT");
        return Map.ofEntries(Map.entry("type","COMMAND"),Map.entry("commandId",c.getId().toString()),
                Map.entry("runId",c.getRunId().toString()), Map.entry("invocationId",c.getInvocationId().toString()),
                Map.entry("fenceToken",c.getFence()), Map.entry("deadline",c.getDeadline().toString()),
                Map.entry("capability","record".equals(c.getKind()) ? AUDIO : SCOPE),
                Map.entry("origin","record".equals(c.getKind()) ? LOCAL : ORIGIN), Map.entry("action", query ? "receipt" : c.getKind()),
                Map.entry("idempotencyKey", c.getPayload().getOrDefault("businessKey",c.getId().toString())),
                Map.entry("input", c.getPayload()));
    }

    Map<String, Object> receive(DeviceEntity d, Map<String, Object> data, String type) {
        var c = commands.findLockedByOwnerIdAndId(d.getOwnerId(), Long.valueOf((String)data.get("commandId"))).orElseThrow();
        if (!c.getDeviceId().equals(d.getId()) || !d.getSessionId().equals(c.getConnection())
                || !(data.get("fenceToken") instanceof Number n) || n.longValue() != c.getFence()) throw new TaskConflict();
        var ack = Map.<String,Object>of("type","EVENT_ACK","commandId",c.getId().toString());
        if (!ACTIVE.contains(c.getState())) return Map.of("type","EVENT_ACK","commandId",c.getId().toString(),"terminal",true);
        if (!allowed(c,d)) {
            abort(c);
            return Map.of("type","CANCEL","commandId",c.getId().toString());
        }
        if ("SENT".equals(c.getState()) && !"COMMAND_ACK".equals(type)) throw new TaskConflict();
        if ("record".equals(c.getKind())) {
            // 设备只能报告录音进度和失败。成功必须由服务端校验对象后确认。
            var m = meetings.findByOwnerIdAndRunId(c.getOwnerId(), c.getRunId()).orElseThrow();
            if (!m.getId().toString().equals(data.get("recordingId"))) throw new TaskConflict();
            String status = Objects.toString(data.get("status"), "");
            if ("COMMAND_RESULT".equals(type)) {
                if (!Set.of("FAILED","CANCELLED").contains(status)) throw new TaskConflict();
                complete(c,status,status);
                return Map.of("type","EVENT_ACK","commandId",c.getId().toString(),"terminal",true);
            }
            if ("COMMAND_PROGRESS".equals(type)) {
                if (!Set.of("USER_ACTION_REQUIRED","RECORDING","UPLOADING").contains(status)) throw new TaskConflict();
                if (!"UPLOADING".equals(m.getPhase()) && (!"RECORDING".equals(m.getPhase()) || !"USER_ACTION_REQUIRED".equals(status)))
                    m.setPhase(status);
            }
        }
        switch (type) {
            case "COMMAND_ACK" -> {
                if ("SENT".equals(c.getState())) c.setState("ACKED");
            }
            case "COMMAND_PROGRESS" -> {
                if (List.of("ACKED","RUNNING","TAKEOVER").contains(c.getState())) {
                    c.setState("TAKEOVER".equals(data.get("status")) ? "TAKEOVER" : "RUNNING");
                    steps.findByOwnerIdAndRunIdOrderById(c.getOwnerId(),c.getRunId()).getFirst().setReason(c.getState());
                }
            }
            case "EVENT" -> {
                if (!"scan".equals(c.getKind()) || !"HR".equals(data.get("event"))) throw new TaskConflict();
                // 每次扫描只提交一个 HR 事件批次，重连重放复用命令号。
                if (inbox.findByConsumerAndEventIdIn("device-hr",List.of(c.getId())).isEmpty()) {
                    provider.ingest(c, data, "MESSAGE");
                    record(c,"device-hr","HR");
                }
            }
            case "COMMAND_RESULT" -> {
                String state = (String)data.get("status");
                if (!Set.of("SUCCEEDED","FAILED","CANCELLED","UNKNOWN_EFFECT").contains(state)) throw new TaskConflict();
                if ("UNKNOWN_EFFECT".equals(state)) {
                    c.setState(state);
                    steps.findByOwnerIdAndRunIdOrderById(c.getOwnerId(), c.getRunId()).getFirst().setReason("RECONCILE");
                    return ack;
                }
                if ("SUCCEEDED".equals(state)) {
                    if ("scan".equals(c.getKind())) provider.ingest(c, data, "JOB");
                    else if (!("mock-" + c.getPayload().get("businessKey")).equals(data.get("receipt")))
                        throw new TaskConflict();
                }
                complete(c,state,Objects.toString(data.get("receipt"),state));
            }
            default -> throw new TaskConflict();
        }
        return ack;
    }

    void expire() {
        commands.findFirstByStateInAndDeadlineBeforeOrderByDeadline(ACTIVE,clock.instant())
                .or(() -> commands.findFirstByStateInAndDeviceRevokedTrueOrderById(ACTIVE))
                .or(() -> commands.findFirstByStateInAndRunStateOrderById(ACTIVE,CANCELLED))
                .ifPresent(this::abort);
    }

    private void abort(DeviceCommandEntity c) {
        boolean uncertain = c.getKind().equals("send") && !c.getState().equals("QUEUED");
        complete(c, uncertain ? "UNCONFIRMED" : "CANCELLED",
                uncertain ? "UNKNOWN_EFFECT" : clock.instant().isBefore(c.getDeadline()) ? "CANCELLED" : "EXPIRED");
    }

    private void record(DeviceCommandEntity c, String consumer, String state) {
        var msg = new InboxEntity();
        msg.setOwnerId(c.getOwnerId());
        msg.setConsumer(consumer);
        msg.setKind(state);
        msg.setEventId(c.getId());
        msg.setCorrelation(c.getRunId().toString());
        msg.setConsumed(true);
        inbox.save(msg);
    }

    void complete(DeviceCommandEntity c, String state, String result) {
        var owner = c.getOwnerId();
        c.setState(state);
        c.setResult(Map.of("text",result));
        // 结果、Inbox、等待和步骤同事务提交，运行状态触发器生成 Outbox。
        record(c,"device",state);
        if ("record".equals(c.getKind())) {
            var m = meetings.findByOwnerIdAndRunId(owner,c.getRunId()).orElseThrow();
            if ("DELETED".equals(m.getPhase())) return;
            m.setPhase("SUCCEEDED".equals(state) ? "ASR" : result);
            m.setDueAt(clock.instant());
            if ("SUCCEEDED".equals(state)) {
                steps.findByOwnerIdAndRunIdOrderById(owner,c.getRunId()).getFirst().setReason("ASR");
                return;
            }
        }
        items.findByOwnerIdAndRunId(owner,c.getRunId()).ifPresent(item -> item.setStatus(state));
        finish(owner,c.getRunId(),state,result);
    }

    void finish(Long owner, Long runId, String state, String result) {
        var wait = waits.findLockedByOwnerIdAndRunIdAndPhaseIn(owner,runId,List.of("DEVICE"));
        var run = runs.findLockedByOwnerIdAndId(owner,runId).orElseThrow();
        if (run.getState() != WAITING_EVENT) return;
        var step = steps.findLockedByOwnerIdAndRunIdOrderById(owner,runId).getFirst();
        wait.orElseThrow().setPhase(state);
        if ("SUCCEEDED".equals(state)) {
            run.setState(QUEUED);
            step.setStatus(QUEUED);
            run.setState(RUNNING);
            step.setStatus(RUNNING);
            run.setState(SUCCEEDED);
            step.setStatus(SUCCEEDED);
            step.setOutput(Map.of("text",result));
            step.setReason(null);
        } else {
            run.setState("CANCELLED".equals(result) ? CANCELLED : FAILED);
            step.setStatus(run.getState());
            step.setReason(result);
        }
        checkpoints.save(ExecutionJournalImpl.snapshot(run,step));
    }
}
