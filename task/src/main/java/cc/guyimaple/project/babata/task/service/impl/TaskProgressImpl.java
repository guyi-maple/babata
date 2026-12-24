package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.domain.task.TaskApproval;
import cc.guyimaple.project.babata.domain.task.TaskEffect;
import cc.guyimaple.project.babata.domain.task.TaskConflict;
import cc.guyimaple.project.babata.domain.task.TaskState;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import cc.guyimaple.project.babata.task.domain.entity.TaskEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskProgressEntity;
import cc.guyimaple.project.babata.task.domain.repository.TaskProgressRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRepository;
import cc.guyimaple.project.babata.task.service.TaskProgress;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** 用任务行锁串行化授权变更、额度消费和回执登记。 */
@Service
@Transactional
@RequiredArgsConstructor
public class TaskProgressImpl implements TaskProgress {
    private final OwnerContext owners;
    private final TaskRepository tasks;
    private final TaskProgressRepository progress;
    private final Clock clock;
    private final RevisionLog log;

    private TaskEntity locked(long id) {
        return tasks.findLockedByOwnerIdAndId(owners.currentId(), id)
                .filter(t -> !Boolean.TRUE.equals(t.getPolicySnapshot().get("retired"))).orElseThrow(TaskConflict::new);
    }

    private TaskProgressEntity entry(TaskEntity task, String key) {
        return progress.findByOwnerIdAndTaskIdAndBusinessKey(task.getOwnerId(), task.getId(), key).orElseGet(() -> {
            var row = new TaskProgressEntity();
            row.setTaskId(task.getId());
            row.setOwnerId(task.getOwnerId());
            row.setBusinessKey(key);
            row.setData(new HashMap<>());
            return row;
        });
    }

    private void check(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max) throw new IllegalArgumentException();
    }

    /** 用户显式确认整组参数，每次替换都会使旧授权引用失效。 */
    public void approve(long id, long version, TaskApproval a) {
        check(a.operation(), 128);
        check(a.target(), 512);
        check(a.payload(), 32000);
        if (a.quota() < 1 || a.expiresAt() == null || !clock.instant().isBefore(a.expiresAt())
                || a.preferences() == null || a.preferences().size() > 64) throw new IllegalArgumentException();
        a.preferences().forEach((k,v) -> { check(k,128); check(v,1024); });
        var task = locked(id);
        if (task.getState() != TaskState.ACTIVE || task.getVersion() != version) throw new TaskConflict();
        var config = entry(task, "config");
        var grant = Long.toString(task.getTriggerVersion() + 1);
        config.setData(new HashMap<>(Map.of("preferences", a.preferences(), "operation", a.operation(),
                "target", a.target(), "payload", a.payload(), "remaining", a.quota(),
                "expires", a.expiresAt().toString(), "grant", grant)));
        progress.save(config);
        task.getPolicySnapshot().put("grantRevision", grant);
        log.record(task);
    }

    /** 撤销引用并清零余额，迟到的对账结果仍可登记。 */
    public void revoke(long id, long version) {
        var task = locked(id);
        if (task.getVersion() != version || task.getPolicySnapshot().remove("grantRevision") == null)
            throw new TaskConflict();
        entry(task, "config").getData().put("remaining", 0);
        log.record(task);
    }

    /** 只向当前账户展示进度，未配置时返回空记录。 */
    @Transactional(readOnly = true)
    public Map<String,Object> read(long id, String key) {
        var task = tasks.findByOwnerIdAndId(owners.currentId(), id).orElseThrow();
        return Map.of("config", entry(task, "config").getData(), "position", entry(task, "cursor").getData(),
                "effect", key == null ? Map.of() : entry(task, "effect:" + key).getData());
    }

    private TaskProgressEntity effect(TaskEntity task, TaskEffect request) {
        check(request.key(), 256);
        var row = entry(task, "effect:" + request.key());
        if (!row.getData().isEmpty() && !matches(row.getData(), request)) throw new TaskConflict();
        return row;
    }

    private boolean matches(Map<String,Object> data, TaskEffect request) {
        return Objects.equals(data.get("operation"), request.operation())
                && Objects.equals(data.get("target"), request.target())
                && Objects.equals(data.get("payload"), request.payload());
    }

    /** 在外部调用前扣减额度，进程崩溃后也不能凭另一个运行号重发。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public String reserve(long id, TaskEffect request) {
        var task = locked(id);
        var row = effect(task, request);
        if (!row.getData().isEmpty()) return row.getData().containsKey("receipt") ? "CONFIRMED" : "RECONCILE";
        var grant = entry(task, "config").getData();
        if (task.getState() != TaskState.ACTIVE || !grant.containsKey("grant")
                || !grant.get("grant").equals(task.getPolicySnapshot().get("grantRevision"))
                || !matches(grant, request) || (int) grant.get("remaining") <= 0
                || !clock.instant().isBefore(Instant.parse((String) grant.get("expires")))) throw new TaskConflict();
        grant.put("remaining", (int) grant.get("remaining") - 1);
        row.setData(Map.of("operation", request.operation(), "target", request.target(), "payload", request.payload(),
                "grant", grant.get("grant"), "state", "RECONCILE"));
        progress.save(row);
        return "SEND";
    }

    /** 合并首次成功回执，重放旧回执不回退当前游标。 */
    public void settle(long id, TaskEffect request, String receipt, String result, String cursor) {
        check(receipt, 1024);
        check(result, 1024);
        check(cursor, 1024);
        var task = locked(id);
        var data = effect(task, request).getData();
        if (data.isEmpty()) throw new TaskConflict();
        var confirmation = Map.of("receipt", receipt, "result", result, "cursor", cursor, "state", "CONFIRMED");
        if (data.containsKey("receipt")) {
            if (!data.entrySet().containsAll(confirmation.entrySet())) throw new TaskConflict();
            return;
        }
        data.putAll(confirmation);
        var position = entry(task, "cursor");
        position.setData(Map.of("cursor", cursor, "key", request.key()));
        progress.save(position);
    }
}
