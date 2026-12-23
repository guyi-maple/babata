package cc.guyimaple.project.babata.device.service.impl;

import cc.guyimaple.project.babata.device.domain.entity.*;
import cc.guyimaple.project.babata.device.domain.repository.*;
import cc.guyimaple.project.babata.device.service.RecruitmentService;
import cc.guyimaple.project.babata.domain.task.*;
import cc.guyimaple.project.babata.domain.task.service.TaskRunService;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import cc.guyimaple.project.babata.task.domain.entity.*;
import cc.guyimaple.project.babata.task.domain.repository.*;
import cc.guyimaple.project.babata.task.service.WaitService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;

/** 组织模拟任务的手动与定时触发，绑定每次操作的设备及授权。 */
@Service
@Transactional
@RequiredArgsConstructor
public class RecruitmentServiceImpl implements RecruitmentService {
    private final OwnerContext owners;
    private final Clock clock;
    private final DeviceRepository devices;
    private final TaskRepository tasks;
    private final TaskRunRepository runs;
    private final TaskStepRepository steps;
    private final TaskWaitRepository waits;
    private final WaitService approvals;
    private final TaskRunService control;
    private final RecruitmentPlanRepository plans;
    private final RecruitmentItemRepository items;
    private final DeviceCommandRepository commands;
    private final CommandGateway gateway;

    /** 按账户分别批量查询，隐藏命令输入、连接标识和授权材料。 */
    @Transactional(readOnly = true)
    public Map<String, Object> dashboard() {
        var owner = owners.currentId();
        var entries = items.findTop100ByOwnerIdOrderByIdDesc(owner);
        var states = new HashMap<Long,String>();
        var ids = entries.stream().map(RecruitmentItemEntity::getRunId).filter(Objects::nonNull).toList();
        if (!ids.isEmpty()) runs.findAllById(ids)
                .forEach(r -> states.put(r.getId(),r.getState().name()));
        var taskStates = new HashMap<Long,TaskState>();
        var schedules = plans.findByOwnerIdOrderByIdDesc(owner);
        if (!schedules.isEmpty()) tasks.findAllById(schedules.stream().map(RecruitmentPlanEntity::getTaskId).toList())
                .forEach(t -> taskStates.put(t.getId(),t.getState()));
        return Map.of("plans", schedules.stream().map(p ->
                Map.of("id",p.getTaskId().toString(),"deviceId",p.getDeviceId().toString(),"options",p.getOptions(),
                        "nextAt",Objects.toString(p.getNextAt(),""),"stopAt",p.getStopAt(),"used",LocalDate.now(clock.withZone(ZoneId.of("Asia/Shanghai"))).toString()
                                .equals(p.getQuotaDate()) ? p.getUsed() : 0,
                        "paused",taskStates.get(p.getTaskId()) == TaskState.PAUSED,
                        "stopped",p.isStopped() || !p.getStopAt().isAfter(clock.instant()))).toList(),
                "items",entries.stream().map(i -> Map.of("id",i.getId().toString(),"taskId",i.getTaskId().toString(),
                        "kind",i.getKind(),"externalId",i.getExternalId(),"thread",i.getThreadId(),"body",i.getBody(),
                        "draft",Objects.toString(i.getDraft(),""),"evidence",i.getEvidence(),
                        "status",states.getOrDefault(i.getRunId(),i.getStatus()),"runId",Objects.toString(i.getRunId(),""))).toList(),
                "commands",commands.findTop100ByOwnerIdOrderByIdDesc(owner).stream().map(c ->
                        Map.of("id",c.getId().toString(),"runId",c.getRunId().toString(),"deviceId",c.getDeviceId().toString(),
                                "action",c.getKind(),"state",c.getState(),"deadline",c.getDeadline(),
                                "receipt",c.getResult()==null ? "" : c.getResult().get("text"))).toList());
    }

    private int number(Map<String,String> o, String key, int low, int high) {
        int value = Integer.parseInt(o.get(key));
        if (value < low || value > high) throw new IllegalArgumentException();
        return value;
    }

    /** 仅接受固定模拟账号、合成资料和有限的处理预算。 */
    public String create(Map<String,String> o) {
        var owner = owners.currentId();
        if (!o.keySet().equals(Set.of("deviceId","resume","region","keyword","salary","work","exclude","limit",
                "minutes","days","strategy","scenario")) || o.values().stream().anyMatch(s -> s == null || s.length()>80)
                || !List.of("Java-v1","Go-v1").contains(o.get("resume"))
                || !List.of("draft","confirm").contains(o.get("strategy"))
                || !List.of("normal","takeover","limit","lost","injection","failed").contains(o.get("scenario")))
            throw new IllegalArgumentException();
        number(o,"limit",1,100);
        number(o,"salary",0,999);
        int minutes = number(o,"minutes",0,1440);
        int days = number(o,"days",1,30);
        var task = new TaskEntity();
        task.setOwnerId(owner);
        task.setState(TaskState.ACTIVE);
        task.setObjective("模拟求职 · " + o.get("keyword"));
        task.setExecutorRef(CommandGateway.SCOPE);
        // 选择时冻结设备标签，后续重连不得静默切换到另一用途。
        var device = devices.findLockedByOwnerIdAndId(owner,Long.valueOf(o.get("deviceId"))).orElseThrow();
        var snapshot = new HashMap<String,Object>(o);
        snapshot.put("deviceTag",device.getTag());
        task.setPolicySnapshot(snapshot);
        tasks.save(task);
        var plan = new RecruitmentPlanEntity();
        plan.setTaskId(task.getId());
        plan.setOwnerId(owner);
        plan.setDeviceId(Long.valueOf(o.get("deviceId")));
        plan.setOptions(task.getPolicySnapshot());
        plan.setStopAt(clock.instant().plus(Duration.ofDays(days)));
        plan.setQuotaDate("");
        if (minutes > 0) plan.setNextAt(clock.instant().plusSeconds(60L*minutes));
        plans.save(plan);
        search(plan);
        return task.getId().toString();
    }

    /** 暂停保留计划，停止取消未完成运行且不允许恢复。 */
    public void action(long task, String action) {
        var owner = owners.currentId();
        var p = plans.findLockedByOwnerIdAndTaskId(owner,task).orElseThrow();
        var t = tasks.findLockedByOwnerIdAndId(owner,task).orElseThrow();
        if (p.isStopped()) throw new TaskConflict();
        switch (action) {
            case "pause" -> t.setState(TaskState.PAUSED);
            case "resume" -> t.setState(TaskState.ACTIVE);
            case "search" -> search(p);
            case "stop" -> {
                t.setState(TaskState.CANCELLED);
                p.setStopped(true);
                p.setNextAt(null);
                active(p).ifPresent(r -> control.cancel(owner,r.getId()));
            }
            default -> throw new IllegalArgumentException();
        }
    }

    private Optional<TaskRunEntity> active(RecruitmentPlanEntity p) {
        return runs.findFirstByOwnerIdAndTaskIdAndStateNotIn(p.getOwnerId(),p.getTaskId(),
                Set.of(ExecutionState.FAILED,ExecutionState.SUCCEEDED,ExecutionState.CANCELLED));
    }

    /** 每轮只领取一项，暂停、重入及失效授权均跳过，不补发积压搜索。 */
    public void tick() {
        var now = clock.instant();
        plans.findFirstByStoppedFalseAndNextAtLessThanEqualOrderByNextAt(now).ifPresent(p -> {
            if (!p.getStopAt().isAfter(now)) {
                p.setNextAt(null);
                p.setStopped(true);
                return;
            }
            p.setNextAt(now.plusSeconds(60L*Integer.parseInt(p.getOptions().get("minutes").toString())));
            try { search(p); } catch (TaskConflict skipped) {
                // 下次触发时重新检查授权、额度及正在运行的任务。
            }
        });
    }

    private void check(RecruitmentPlanEntity p) {
        var device = devices.findById(p.getDeviceId()).filter(d -> d.getOwnerId().equals(p.getOwnerId())).orElseThrow();
        if (!device.getTag().equals(p.getOptions().get("deviceTag")) || device.isRevoked()
                || p.isStopped() || !clock.instant().isBefore(p.getStopAt())
                || tasks.findByOwnerIdAndId(p.getOwnerId(),p.getTaskId()).orElseThrow().getState()!=TaskState.ACTIVE
                || active(p).isPresent()) throw new TaskConflict();
    }

    private void search(RecruitmentPlanEntity p) {
        check(p);
        var g = gateway.authorize(p.getOwnerId(),p.getDeviceId());
        if (LocalDate.now(clock.withZone(ZoneId.of("Asia/Shanghai"))).toString().equals(p.getQuotaDate())
                && p.getUsed() >= Integer.parseInt(p.getOptions().get("limit").toString())) throw new TaskConflict();
        g.setUsedCalls(g.getUsedCalls()+1);
        var run = launch(p,null,g.getId());
        gateway.queue(p,run,g.getId(),"scan",Map.of("scenario",p.getOptions().get("scenario")));
    }

    /** 修改未决草稿会先取消旧运行，发送后的写入不可重新送审。 */
    public String submit(long id, String text) {
        if (text == null || text.isBlank() || text.length()>1000) throw new IllegalArgumentException();
        var owner = owners.currentId();
        var item = items.findLockedByOwnerIdAndId(owner,id).orElseThrow();
        var p = plans.findLockedByOwnerIdAndTaskId(owner,item.getTaskId()).orElseThrow();
        if (!"confirm".equals(p.getOptions().get("strategy")) || !List.of("PENDING","DRAFT").contains(item.getStatus()))
            throw new TaskConflict();
        if (items.findFirstByOwnerIdAndThreadIdAndStatus(owner,item.getThreadId(),"PENDING")
                .filter(other -> !other.getId().equals(id)).isPresent()) throw new TaskConflict();
        if (item.getRunId()!=null) {
            var old = runs.findByOwnerIdAndId(owner,item.getRunId()).orElseThrow();
            if (commands.findByOwnerIdAndRunId(owner,old.getId()).isPresent()) throw new TaskConflict();
            control.cancel(owner,old.getId());
        }
        check(p);
        var grant = gateway.authorize(owner,p.getDeviceId());
        if (!MockRecruitment.reserve(p,clock)) throw new TaskConflict();
        item.setStatus("PENDING");
        item.setDraft(text);
        return launch(p,item,grant.getId()).getId().toString();
    }

    private TaskRunEntity launch(RecruitmentPlanEntity p, RecruitmentItemEntity item, Long grant) {
        var run = new TaskRunEntity();
        run.setOwnerId(p.getOwnerId());
        run.setTaskId(p.getTaskId());
        run.setTriggerKey(UUID.randomUUID().toString());
        run.setPlanVersion(1);
        var end = clock.instant().plusSeconds(900);
        run.setDeadline(end.isBefore(p.getStopAt()) ? end : p.getStopAt());
        var policy = new HashMap<>(p.getOptions());
        if (item != null) {
            policy.put("target",MockRecruitment.target(item,p));
            policy.put("mode","MOCK");
            policy.put("grantId",grant.toString());
        }
        run.setVersionSnapshot(Map.of("kind","device","policy",policy,"approvalKind",CommandGateway.SCOPE));
        run.setState(item==null ? ExecutionState.WAITING_EVENT : ExecutionState.WAITING_USER);
        runs.save(run);
        var step = new TaskStepEntity();
        step.setOwnerId(p.getOwnerId());
        step.setRunId(run.getId());
        step.setPlanVersion(1);
        step.setLogicalStepId("main");
        step.setExecutorRef(CommandGateway.SCOPE);
        step.setStatus(run.getState());
        step.setDueAt(clock.instant());
        step.setInput(Map.of("text",item==null ? "模拟搜索" : item.getDraft()));
        steps.save(step);
        // 写入复用审批中心，读取直接登记设备等待，均在提交后才可派发。
        if (item!=null) {
            item.setRunId(run.getId());
            approvals.register(run,step);
        } else {
            var wait = new TaskWaitEntity();
            wait.setOwnerId(p.getOwnerId());
            wait.setRunId(run.getId());
            wait.setStepId(step.getId());
            wait.setKind(CommandGateway.SCOPE);
            wait.setCorrelation(run.getId().toString());
            wait.setPhase("DEVICE");
            wait.setExpiresAt(run.getDeadline());
            step.setReason("DEVICE");
            waits.save(wait);
        }
        return run;
    }
}
