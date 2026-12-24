package cc.guyimaple.project.babata.orchestration.service.impl;

import cc.guyimaple.project.babata.capability.domain.entity.CapabilityEntity;
import cc.guyimaple.project.babata.capability.domain.entity.CapabilityInvocationEntity;
import cc.guyimaple.project.babata.security.domain.entity.PermissionGrantEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskWaitEntity;
import cc.guyimaple.project.babata.capability.domain.repository.CapabilityInvocationRepository;
import cc.guyimaple.project.babata.capability.domain.repository.CapabilityRepository;
import cc.guyimaple.project.babata.security.domain.repository.PermissionGrantRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRunRepository;
import cc.guyimaple.project.babata.task.service.ExternalApproval;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;

/** 每次调用独立授权，审批中心负责锁定授权、核验摘要并扣减唯一额度。 */
@Service
@RequiredArgsConstructor
public class FlowGramApproval implements ExternalApproval {
    static final String SCOPE = "flowgram.run@1";
    private final PermissionGrantRepository grants;
    private final CapabilityRepository capabilities;
    private final CapabilityInvocationRepository invocations;
    private final TaskRunRepository runs;
    private final FlowGramWorker worker;
    private final Clock clock;
    private final ObjectMapper json;

    long reserve(long owner, long id, int revision, Instant deadline) {
        // 调用方已锁定定义，同版本共用能力，拒绝或取消后不能复用本次授权。
        String code = "flowgram." + id;
        var capability = capabilities.findByOwnerIdAndCodeAndVersionNo(owner, code, revision).orElseGet(() -> {
            var row = new CapabilityEntity();
            row.setOwnerId(owner);
            row.setCode(code);
            row.setVersionNo(revision);
            return capabilities.save(row);
        });
        var grant = new PermissionGrantEntity();
        grant.setOwnerId(owner);
        grant.setResourceId(capability.getId());
        grant.setOrigin(code + "@" + revision);
        grant.setScope(SCOPE);
        grant.setDataScope("private");
        grant.setMaxCalls(1);
        grant.setExpiresAt(deadline);
        return grants.save(grant).getId();
    }

    /** 标记为调度器可以领取的外部工作流。 */
    @Override
    public String pendingPhase() {
        return "FLOWGRAM";
    }

    /** 仅认领原生工作流的单次执行审批。 */
    @Override
    public boolean supports(String kind) {
        return SCOPE.equals(kind);
    }

    /** 提交和批准时均要求部署授权、资源版本与待执行目标一致。 */
    @Override
    public boolean permitted(TaskWaitEntity wait) {
        return allowed(wait, 0);
    }

    boolean allowed(TaskWaitEntity wait, long used) {
        if (!worker.enabled(wait.getOwnerId()) || !supports(wait.getKind())) return false;
        var grant = grants.findById(wait.getGrantId()).orElse(null);
        if (grant == null || !wait.getOwnerId().equals(grant.getOwnerId()) || !SCOPE.equals(grant.getScope())
                || !wait.getCorrelation().equals(grant.getOrigin()) || !"private".equals(grant.getDataScope())
                || !"REQUIRED".equals(grant.getApprovalMode()) || grant.getRevokedAt() != null
                || !clock.instant().isBefore(grant.getExpiresAt()) || grant.getMaxCalls() != 1
                || grant.getUsedCalls() != used) return false;
        return capabilities.findByIdAndOwnerId(grant.getResourceId(), wait.getOwnerId())
                .filter(c -> wait.getCorrelation().equals(c.getCode() + "@" + c.getVersionNo())).isPresent();
    }

    /** 同一事务登记唯一调用和审批摘要，后台只认已消费的审批。 */
    @Override
    public void enqueue(TaskWaitEntity wait) {
        var grant = grants.findById(wait.getGrantId()).orElseThrow();
        var row = new CapabilityInvocationEntity();
        row.setOwnerId(wait.getOwnerId());
        row.setGrantId(grant.getId());
        row.setCapabilityId(grant.getResourceId());
        row.setIdempotencyKey("flowgram:" + wait.getRunId());
        row.setInput(json.writeValueAsString(Map.of("payloadHash", wait.getPayloadHash())));
        row.setOutput(json.writeValueAsString(Map.of("status", "ACCEPTED", "runId", wait.getRunId().toString())));
        invocations.save(row);
    }

    /** 拒绝、撤销或到期时废弃未消费的单次授权。 */
    @Override
    public void release(TaskWaitEntity wait) {
        grants.findLockedByOwnerIdAndId(wait.getOwnerId(), wait.getGrantId())
                .filter(g -> g.getUsedCalls() == 0 && g.getRevokedAt() == null && SCOPE.equals(g.getScope()))
                .ifPresent(g -> g.setRevokedAt(clock.instant()));
    }

    /** 审计展示网关接受次数和当前持久运行状态。 */
    @Override
    public Map<String, Object> receipt(TaskWaitEntity wait) {
        var run = runs.findByOwnerIdAndId(wait.getOwnerId(), wait.getRunId()).orElseThrow();
        return Map.of("calls", wait.getConsumedAt() == null ? 0 : 1, "result", run.getState().name());
    }
}
