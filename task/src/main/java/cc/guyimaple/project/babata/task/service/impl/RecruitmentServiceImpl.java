package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.device.domain.entity.RecruitmentItemEntity;
import cc.guyimaple.project.babata.device.domain.repository.RecruitmentItemRepository;
import cc.guyimaple.project.babata.domain.task.*;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import cc.guyimaple.project.babata.task.domain.entity.*;
import cc.guyimaple.project.babata.task.domain.repository.*;
import cc.guyimaple.project.babata.task.service.RecruitmentService;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** 复用 P3 岗位记录和合成站规则，按任务行锁串行化限额、消息和审批。 */
@Service
@Transactional
@RequiredArgsConstructor
public class RecruitmentServiceImpl implements RecruitmentService {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final Pattern SALARY = Pattern.compile("(?<![0-9])([0-9]{1,3})(?:-[0-9]{1,3})?[kK]");
    private final TaskRepository tasks;
    private final TaskTriggerRepository timers;
    private final TaskRunRepository runs;
    private final TaskStepRepository steps;
    private final RecruitmentItemRepository records;
    private final OwnerContext owners;
    private final RevisionLog log;
    private final Clock clock;

    /** 只为合成站启用定时器，真实来源没有任何网络或发送入口。 */
    public long create(ProposalContent proposal) {
        var task = new TaskEntity();
        task.setOwnerId(owners.currentId());
        task.setObjective(proposal.objective());
        task.setExecutorRef("recruitment");
        task.setState(TaskState.ACTIVE);
        var policy = new HashMap<String,Object>(proposal.constraints());
        task.setPolicySnapshot(policy);
        tasks.save(task);
        if ("MOCK".equals(policy.get("mode"))) {
            var timer = new TaskTriggerEntity();
            timer.setOwnerId(task.getOwnerId());
            timer.setTaskId(task.getId());
            timer.setType("CRON");
            timer.setTimezone(ZONE.getId());
            timer.setSchedule(proposal.trigger().cron());
            timer.setEnabled(true);
            var next = CronExpression.parse(timer.getSchedule()).next(clock.instant().atZone(ZONE));
            if (next == null) throw new IllegalArgumentException();
            timer.setNextFireAt(next.toInstant());
            timers.save(timer);
            policy.put("timezone", ZONE.getId());
            policy.put("cron", timer.getSchedule());
            policy.put("mockAllowed", true);
        }
        log.record(task);
        return task.getId();
    }

    private TaskEntity locked(long id) {
        var task = tasks.findLockedByOwnerIdAndId(owners.currentId(), id)
                .filter(t -> "recruitment".equals(t.getExecutorRef())).orElseThrow();
        if (task.getState() != TaskState.ACTIVE) throw new TaskConflict();
        return task;
    }

    private List<RecruitmentItemEntity> rows(TaskEntity task) {
        return records.findByOwnerIdAndTaskIdOrderById(task.getOwnerId(), task.getId());
    }

    private boolean mock(TaskEntity task) {
        return "MOCK".equals(task.getPolicySnapshot().get("mode"));
    }

    private boolean allowed(TaskEntity task) {
        return mock(task) && task.getState() == TaskState.ACTIVE
                && Boolean.TRUE.equals(task.getPolicySnapshot().get("mockAllowed"));
    }

    /** 合成站按到期时刻幂等扫描，跨页重复记录在匹配前合并。 */
    public void scan(TaskEntity task, Instant due, Instant now) {
        if (!mock(task) || task.getState() != TaskState.ACTIVE) throw new TaskConflict();
        String key = "CRON:" + due;
        if (runs.findByOwnerIdAndTaskIdAndTriggerKey(task.getOwnerId(), task.getId(), key).isPresent()) return;
        batch(task, MockRecruitment.jobs(), key, now);
    }

    /** 用户主动导入的内容永远不进入合成发送通道。 */
    public void ingest(long task, List<Map<String,String>> jobs) {
        var target = locked(task);
        if (mock(target)) throw new TaskConflict();
        batch(target, jobs, "IMPORT:" + UUID.randomUUID(), clock.instant());
    }

    private String id(String value) {
        if (value == null || !value.matches("[a-zA-Z0-9_-]{1,60}")) throw new IllegalArgumentException();
        return value;
    }

    private RecruitmentItemEntity item(TaskEntity task, String kind, String external, String thread, String body) {
        if (body == null || body.isBlank() || body.length() > 4000) throw new IllegalArgumentException();
        var row = new RecruitmentItemEntity();
        row.setOwnerId(task.getOwnerId());
        row.setTaskId(task.getId());
        row.setKind(kind);
        // 旧表的外部键在账户内唯一，加入任务和会话范围以隔离导入批次所属任务。
        row.setExternalId(task.getId() + ":" + external);
        row.setThreadId(id(thread));
        row.setBody(body);
        return row;
    }

    private void batch(TaskEntity task, List<Map<String,String>> jobs, String key, Instant now) {
        if (jobs == null || jobs.isEmpty() || jobs.size() > 50) throw new IllegalArgumentException();
        var history = rows(task);
        var unique = history.stream().filter(i -> "JOB".equals(i.getKind()))
                .collect(Collectors.toMap(RecruitmentItemEntity::getExternalId, i -> i));
        var added = new ArrayList<RecruitmentItemEntity>();
        for (var job : jobs) {
            var row = item(task, "JOB", id(job.get("id")), job.get("thread"), job.get("body"));
            var old = unique.putIfAbsent(row.getExternalId(), row);
            if (old != null) {
                if (!old.getThreadId().equals(row.getThreadId()) || !old.getBody().equals(row.getBody()))
                    throw new TaskConflict();
                continue;
            }
            match(task, row);
            added.add(row);
        }
        // 限额按上海自然日统计首次沟通，次日先处理之前因限额延后的岗位。
        var day = now.atZone(ZONE).toLocalDate();
        long remaining = Integer.parseInt((String) task.getPolicySnapshot().get("limit"))
                - history.stream().filter(i -> day.equals(i.getContactDay())).count();
        var pending = new ArrayList<>(history);
        pending.addAll(added);
        int sent = 0;
        for (var row : pending) {
            if (!allowed(task) || remaining <= 0) break;
            if (!"LIMIT".equals(row.getStatus())) continue;
            row.setContactDay(day);
            send(task,row);
            remaining--;
            sent++;
        }
        if (added.isEmpty() && !mock(task)) return;
        long run = record(task,key,"新增岗位 " + added.size() + "，首次模拟沟通 " + sent, now);
        added.forEach(row -> row.setRunId(run));
        records.saveAll(added);
    }

    private void match(TaskEntity task, RecruitmentItemEntity row) {
        var options = task.getPolicySnapshot();
        var body = row.getBody();
        var exclude = (String) options.get("exclude");
        var skill = options.get("resume").toString().split("-")[0];
        var salary = SALARY.matcher(body);
        String reason = null;
        if (!body.contains("重庆") || !body.contains("后端")) reason = "地区或岗位方向不符";
        else if (!exclude.isBlank() && body.contains(exclude)) reason = "命中排除项 " + exclude;
        else if (!Pattern.compile("(?i)\\b" + skill + "\\b").matcher(body).find()) reason = "简历技能不匹配";
        else if (!salary.find() || Integer.parseInt(salary.group(1)) < Integer.parseInt((String) options.get("salaryK")))
            reason = "薪资不足或待确认";
        if (reason != null) {
            row.setStatus("SKIPPED");
            row.setEvidence(reason);
            return;
        }
        row.setEvidence(options.get("resume") + " · 重庆后端 · " + salary.group() + " · 符合偏好");
        row.setDraft("您好，我的开发方向是 " + skill + " 后端，希望进一步了解这个岗位。");
        row.setStatus(mock(task) ? "LIMIT" : "DRAFT");
    }

    /** 按原岗位定位会话，重复事件只读旧记录，未决消息阻止同一会话越序。 */
    public void message(long task, String job, String thread, String message, String text) {
        var target = locked(task);
        var history = rows(target);
        var row = item(target,"HR",id(job) + ":" + id(thread) + ":" + id(message),thread,text);
        var original = history.stream().filter(i -> "JOB".equals(i.getKind())
                && i.getExternalId().equals(task + ":" + id(job)) && i.getThreadId().equals(thread))
                .findFirst().orElseThrow();
        if (!Set.of("SENT","HANDOFF").contains(original.getStatus())) throw new TaskConflict();
        var prior = history.stream().filter(i -> i.getExternalId().equals(row.getExternalId())).findFirst();
        if (prior.isPresent()) {
            if (!text.equals(prior.get().getBody())) throw new TaskConflict();
            return;
        }
        if (history.stream().anyMatch(i -> thread.equals(i.getThreadId()) && "HR".equals(i.getKind())
                && Set.of("PENDING","DRAFT").contains(i.getStatus()))) throw new TaskConflict();
        // 仅白名单问题可依据已确认简历自动答复，复合问句、薪资及面试均转人工。
        boolean known = text.strip().matches("请介绍开发方向[。？?]?");
        row.setDraft(known ? "您好，我的开发方向是 " + target.getPolicySnapshot().get("resume").toString().split("-")[0]
                + " 后端。" : "您好，这个问题需要我本人确认后再答复。");
        row.setEvidence(known ? "已确认的简历方向" : "超出自动回复范围，需本人确认");
        row.setStatus(mock(target) ? "PENDING" : "DRAFT");
        if (known && allowed(target)) send(target,row);
        row.setRunId(record(target,"HR:" + row.getExternalId(),row.getStatus() + " · " + row.getDraft(),clock.instant()));
        records.save(row);
    }

    private void send(TaskEntity task, RecruitmentItemEntity row) {
        if (!allowed(task) || row.getReceipt() != null) throw new TaskConflict();
        // P3 合成站回执和业务状态同事务持久化，无网络外发。
        row.setReceipt(MockRecruitment.send(row));
        row.setStatus("SENT");
    }

    /** 审批只适用于不可变的模拟草稿。真实平台仅记录人工接管。 */
    public void decide(long task, long item, long version, String action) {
        var target = locked(task);
        var row = records.findById(item).filter(i -> i.getTaskId().equals(task)
                && i.getOwnerId().equals(target.getOwnerId())).orElseThrow();
        if (row.getVersion() != version || !Set.of("PENDING","DRAFT").contains(row.getStatus()))
            throw new TaskConflict();
        if (action == null) throw new IllegalArgumentException();
        switch (action) {
            case "APPROVE" -> send(target,row);
            case "REJECT" -> row.setStatus("REJECTED");
            case "HANDOFF" -> row.setStatus("HANDOFF");
            default -> throw new IllegalArgumentException();
        }
    }

    /** 只返回所属任务的岗位、会话、证据和回执，不返回设备凭据。 */
    @Transactional(readOnly = true)
    public List<Map<String,Object>> items(long task) {
        var target = tasks.findByOwnerIdAndId(owners.currentId(), task)
                .filter(t -> "recruitment".equals(t.getExecutorRef())).orElseThrow();
        return rows(target).stream().map(i -> Map.<String,Object>ofEntries(
                Map.entry("id",i.getId().toString()), Map.entry("version",i.getVersion()),
                Map.entry("external",i.getExternalId().substring(i.getExternalId().indexOf(':')+1)),
                Map.entry("thread",i.getThreadId()), Map.entry("kind",i.getKind()), Map.entry("body",i.getBody()),
                Map.entry("status",i.getStatus()), Map.entry("evidence",i.getEvidence()),
                Map.entry("draft",Objects.toString(i.getDraft(),"")), Map.entry("receipt",Objects.toString(i.getReceipt(),""))))
                .toList();
    }

    /** 撤权与发送使用同一任务锁，恢复定时任务也不会恢复发送权限。 */
    public void revoke(long task) {
        var target = tasks.findLockedByOwnerIdAndId(owners.currentId(),task)
                .filter(t -> "recruitment".equals(t.getExecutorRef())).orElseThrow();
        if (Boolean.TRUE.equals(target.getPolicySnapshot().get("mockAllowed"))) {
            target.getPolicySnapshot().put("mockAllowed",false);
            log.record(target);
        }
    }

    private long record(TaskEntity task,String key,String summary,Instant now) {
        var run = new TaskRunEntity();
        run.setOwnerId(task.getOwnerId());
        run.setTaskId(task.getId());
        run.setTriggerKey(key);
        run.setPlanVersion(1);
        run.setVersionSnapshot(Map.of("kind","recruitment","policy",new HashMap<>(task.getPolicySnapshot()),
                "triggerVersion",task.getTriggerVersion()));
        run.setDeadline(now.plusSeconds(60));
        run.setState(ExecutionState.SUCCEEDED);
        runs.save(run);
        var step = new TaskStepEntity();
        step.setOwnerId(task.getOwnerId());
        step.setRunId(run.getId());
        step.setPlanVersion(1);
        step.setLogicalStepId("main");
        step.setExecutorRef("recruitment");
        step.setInput(Map.of("kind",key.split(":")[0]));
        step.setOutput(Map.of("text",summary));
        step.setStatus(ExecutionState.SUCCEEDED);
        steps.save(step);
        return run.getId();
    }
}
