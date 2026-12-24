package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.task.web.request.TaskApproval;
import cc.guyimaple.project.babata.task.domain.TaskEffect;
import cc.guyimaple.project.babata.task.domain.enums.TaskState;
import cc.guyimaple.project.babata.task.domain.entity.TaskEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskProgressEntity;
import cc.guyimaple.project.babata.common.exception.TaskConflict;
import cc.guyimaple.project.babata.task.domain.repository.TaskProgressRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRepository;
import cc.guyimaple.project.babata.security.service.OwnerContext;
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
    private final cc.guyimaple.project.babata.task.domain.repository.TaskStepRepository steps;
    private final cc.guyimaple.project.babata.task.domain.repository.TaskRunRepository runs;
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
        var namespace = namespace(a.namespace());
        task.getPolicySnapshot().put("namespace", namespace);
        task.getPolicySnapshot().put("preferences", a.preferences());
        var config = entry(task, prefix(namespace) + "config");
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
        entry(task, prefix(active(task)) + "config").getData().put("remaining", 0);
        log.record(task);
    }

    /** 只向当前账户展示进度，未配置时返回空记录。 */
    @Transactional(readOnly = true)
    public Map<String,Object> read(long id, String key) {
        var task = tasks.findByOwnerIdAndId(owners.currentId(), id).orElseThrow();
        return view(task, active(task), key);
    }

    private String namespace(String name) {
        if (name == null) return "default";
        if (!name.matches("[a-zA-Z0-9_-]{1,64}")) throw new IllegalArgumentException();
        return name;
    }

    private String active(TaskEntity task) {
        return (String) task.getPolicySnapshot().getOrDefault("namespace","default");
    }

    private String prefix(String name) {
        // 默认空间继续识别升级前的去重键。
        return "default".equals(namespace(name)) ? "" : "ns:" + name + ":";
    }

    private String cursor(TaskEntity task, String name) {
        return prefix(name) + "cursor" + task.getPolicySnapshot().getOrDefault("cursorEpoch","");
    }

    /** 历史空间只允许本人查看，不据此恢复旧授权。 */
    @Transactional(readOnly = true)
    public Map<String,Object> read(long id, String name, String key) {
        return view(tasks.findByOwnerIdAndId(owners.currentId(), id).orElseThrow(), namespace(name), key);
    }

    private Map<String,Object> view(TaskEntity task, String name, String key) {
        if (key != null) check(key,256);
        var data = key == null ? Map.<String,Object>of() : entry(task, prefix(name) + "effect:" + key).getData();
        if (data.containsKey("resultHash") && data.containsKey("result")
                && !hash((String)data.get("result")).equals(data.get("resultHash"))) throw new TaskConflict();
        var config = entry(task, prefix(name) + "config").getData();
        var effectPrefix = prefix(name) + "effect:";
        // 只展示回执状态和下载定位信息，不在批量摘要中返回操作参数。
        var recent = progress.findTop10ByOwnerIdAndTaskIdAndBusinessKeyStartingWithOrderByUpdateAtDescIdDesc(
                task.getOwnerId(),task.getId(),effectPrefix).stream().map(row -> Map.of(
                        "key",row.getBusinessKey().substring(effectPrefix.length()),
                        "state",row.getData().get("state"),
                        "asset",row.getData().containsKey("result") ? row.getData().getOrDefault("asset",Map.of()) : Map.of()))
                .toList();
        return Map.of("namespace", name, "config", config, "recent", recent,
                "bound", config.containsKey("grant") && config.get("grant").equals(task.getPolicySnapshot().get("grantRevision")),
                "position", entry(task, cursor(task,name)).getData(), "effect", data);
    }

    private String hash(String value) {
        return hash(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private String hash(byte[] bytes) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(bytes));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** 清理结果引用时保留摘要、回执和未决操作，防止因清理而重复发送。 */
    public void purge(long id, String name, String key) {
        check(key,256);
        var task = locked(id);
        var data = entry(task, prefix(name) + "effect:" + key).getData();
        if (!data.containsKey("receipt") || !(data.get("retainUntil") instanceof String until)
                || clock.instant().isBefore(Instant.parse(until))) throw new TaskConflict();
        data.remove("result");
        if (data.containsKey("asset")) {
            var asset = entry(task,prefix(name) + "asset:" + key);
            if (asset.getId() != null) progress.delete(asset);
        }
    }

    private TaskProgressEntity effect(TaskEntity task, TaskEffect request) {
        check(request.key(), 256);
        var row = entry(task, prefix(request.namespace()) + "effect:" + request.key());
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
        if (!active(task).equals(namespace(request.namespace()))) throw new TaskConflict();
        var grant = entry(task, prefix(active(task)) + "config").getData();
        if (task.getState() != TaskState.ACTIVE || !grant.containsKey("grant")
                || !grant.get("grant").equals(task.getPolicySnapshot().get("grantRevision"))
                || !matches(grant, request) || (int) grant.get("remaining") <= 0
                || !clock.instant().isBefore(Instant.parse((String) grant.get("expires")))) throw new TaskConflict();
        grant.put("remaining", (int) grant.get("remaining") - 1);
        row.setData(Map.of("operation", request.operation(), "target", request.target(), "payload", request.payload(),
                "grant", grant.get("grant"), "state", "RECONCILE",
                "epoch", task.getPolicySnapshot().getOrDefault("cursorEpoch","")));
        progress.save(row);
        return "SEND";
    }

    /** 合并首次成功回执，重放旧回执不回退当前游标。 */
    public void settle(long id, TaskEffect request, String receipt, String result, String cursor) {
        check(receipt, 1024);
        check(result, 1024);
        check(cursor, 1024);
        var task = locked(id);
        var row = effect(task, request);
        var data = row.getData();
        if (data.isEmpty()) throw new TaskConflict();
        var confirmation = Map.of("receipt", receipt, "result", result, "cursor", cursor, "state", "CONFIRMED");
        if (data.containsKey("receipt")) {
            if (!receipt.equals(data.get("receipt")) || !cursor.equals(data.get("cursor"))
                    || !hash(result).equals(data.getOrDefault("resultHash",hash(Objects.toString(data.get("result"),"")))))
                throw new TaskConflict();
            return;
        }
        data.putAll(confirmation);
        data.put("resultHash",hash(result));
        data.put("retainUntil",clock.instant().plus(java.time.Duration.ofDays(30)).toString());
        // 旧世代和乱序回执只用于对账，不能使当前游标回退。
        if (!data.getOrDefault("epoch","").equals(task.getPolicySnapshot().getOrDefault("cursorEpoch",""))) return;
        var position = entry(task, cursor(task,request.namespace()));
        if (position.getData().get("reservedAt") instanceof String time && row.getCreateAt().isBefore(Instant.parse(time))) return;
        position.setData(Map.of("cursor", cursor, "key", request.key(), "reservedAt", row.getCreateAt().toString()));
        progress.save(position);
    }

    /** 将小型文件独立保存，普通进度查询只读取摘要、大小和来源。 */
    public void settleAsset(long id, TaskEffect request, String receipt, String result, String cursor,
                            long stepId, byte[] content, String sha256) {
        if (content == null || content.length == 0 || content.length > 1048576 || !hash(content).equals(sha256))
            throw new IllegalArgumentException();
        var task = locked(id);
        var step = steps.findByOwnerIdAndId(task.getOwnerId(),stepId).orElseThrow();
        var run = runs.findByOwnerIdAndId(task.getOwnerId(),step.getRunId())
                .filter(r -> r.getTaskId().equals(id)).orElseThrow(TaskConflict::new);
        var metadata = Map.of("sha256",sha256,"bytes",content.length,"runId",run.getId().toString(),
                "stepId",Long.toString(stepId));
        var data = effect(task,request).getData();
        // 已确认结果不得补挂其他内容，过期清理后重放也不能恢复文件。
        if (data.containsKey("receipt") && !metadata.equals(data.get("asset"))) throw new TaskConflict();
        settle(id,request,receipt,result,cursor);
        if (data.containsKey("asset")) return;
        var asset = entry(task,prefix(request.namespace()) + "asset:" + request.key());
        asset.setData(Map.of("content",java.util.Base64.getEncoder().encodeToString(content)));
        progress.save(asset);
        data.put("asset",metadata);
    }

    /** 下载前再次核对所属任务、稳定业务键和内容摘要。 */
    @Transactional(readOnly = true)
    public byte[] asset(long id, String name, String key) {
        check(key,256);
        var task = tasks.findByOwnerIdAndId(owners.currentId(),id).orElseThrow();
        var meta = entry(task,prefix(name) + "effect:" + key).getData().get("asset");
        var stored = entry(task,prefix(name) + "asset:" + key).getData();
        if (!(meta instanceof Map<?,?> info) || !(stored.get("content") instanceof String encoded))
            throw new java.util.NoSuchElementException();
        var bytes = java.util.Base64.getDecoder().decode(encoded);
        if (!hash(bytes).equals(info.get("sha256"))) throw new TaskConflict();
        return bytes;
    }
}
