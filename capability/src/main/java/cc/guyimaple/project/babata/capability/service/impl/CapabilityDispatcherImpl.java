package cc.guyimaple.project.babata.capability.service.impl;

import cc.guyimaple.project.babata.capability.BuiltinTool;
import cc.guyimaple.project.babata.capability.CatalogTool;
import cc.guyimaple.project.babata.capability.IdempotencyConflict;
import cc.guyimaple.project.babata.capability.InvocationResult;
import cc.guyimaple.project.babata.capability.service.CapabilityDispatcher;
import cc.guyimaple.project.babata.capability.service.PlanCall;
import cc.guyimaple.project.babata.capability.domain.entity.CapabilityEntity;
import cc.guyimaple.project.babata.capability.domain.entity.CapabilityInvocationEntity;
import cc.guyimaple.project.babata.security.domain.entity.PermissionGrantEntity;
import cc.guyimaple.project.babata.security.domain.repository.AccountRepository;
import cc.guyimaple.project.babata.capability.domain.repository.CapabilityInvocationRepository;
import cc.guyimaple.project.babata.capability.domain.repository.CapabilityRepository;
import cc.guyimaple.project.babata.security.domain.repository.PermissionGrantRepository;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** 按账户分发内置工具与授权能力，网络查询在数据库事务外执行。 */
@RequiredArgsConstructor
public class CapabilityDispatcherImpl implements CapabilityDispatcher {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final List<String> CODES = List.copyOf(BuiltinTool.catalog().keySet());
    private final List<cc.guyimaple.project.babata.capability.service.PlanTransform> transforms;
    private final TransactionTemplate transactions;
    private final AccountRepository accounts;
    private final CapabilityRepository capabilities;
    private final PermissionGrantRepository grants;
    private final CapabilityInvocationRepository invocations;
    private final OwnerContext owners;

    /** 当前账户首次发现工具时只登记能力标识，无需创建授权。 */
    @Override
    @Transactional
    public List<CatalogTool> catalog() {
        var owner = owners.currentId();
        var rows = capabilities.findByOwnerIdAndVersionNoAndCodeIn(owner, 1, CODES);
        if (rows.size() != CODES.size()) {
            // 并发首次访问时锁定账户并复查，避免重复插入。
            accounts.findLockedById(owner).orElseThrow();
            rows = new ArrayList<>(capabilities.findByOwnerIdAndVersionNoAndCodeIn(owner, 1, CODES));
            var missing = new ArrayList<CapabilityEntity>();
            for (var code : CODES) {
                if (rows.stream().anyMatch(row -> code.equals(row.getCode()))) continue;
                var row = new CapabilityEntity();
                row.setOwnerId(owner);
                row.setCode(code);
                row.setVersionNo(1);
                missing.add(row);
            }
            rows.addAll(capabilities.saveAll(missing));
        }
        var result = new ArrayList<CatalogTool>();
        rows.stream().sorted(Comparator.comparing(CapabilityEntity::getCode)).forEach(row ->
                result.add(new CatalogTool(row.getId(), BuiltinTool.catalog().get(row.getCode()).descriptor())));
        return result;
    }

    /** 按编排定义及版本登记本地服务调用。 */
    @Override
    @Transactional
    public long registerPlan(long definition, int revision, String scope) {
        var owner = owners.currentId();
        if ("asr.transcribe".equals(scope) && transforms.stream().noneMatch(t -> t.ref().equals(scope+"@1")))
            throw new AccessDeniedException("Provider unavailable");
        if (!List.of("team.invoke","creative.render","asr.transcribe").contains(scope)) throw new IllegalArgumentException();
        var capability = new CapabilityEntity();
        capability.setOwnerId(owner);
        capability.setCode(scope + "." + definition);
        capability.setVersionNo(revision);
        var grant = new PermissionGrantEntity();
        grant.setOwnerId(owner);
        grant.setResourceId(capabilities.save(capability).getId());
        grant.setScope(scope);
        grant.setOrigin("local");
        grant.setApprovalMode("READ_ONLY");
        grant.setDataScope("private");
        grant.setExpiresAt(Instant.now().plusSeconds(86400));
        grant.setMaxCalls(100);
        return grants.save(grant).getId();
    }

    /** 批量校验团队版本，调用记录只引用团队版本和已持久化的运行。 */
    @Override
    @Transactional
    public void acceptPlans(long runId, List<PlanCall> calls) {
        var owner = owners.currentId();
        var locked = grants.findLockedByOwnerIdAndIdInOrderById(owner, calls.stream().map(PlanCall::grant).distinct().toList());
        var resources = capabilities.findAllById(locked.stream().map(PermissionGrantEntity::getResourceId).distinct().toList());
        for (var call : calls) {
            var grant = locked.stream().filter(g -> g.getId() == call.grant()).findFirst().orElseThrow();
            var resource = resources.stream().filter(c -> c.getId().equals(grant.getResourceId())).findFirst().orElseThrow();
            // 同一团队经多个路径被选中时，每条路径分别计费并记录调用。
            if (!owner.equals(resource.getOwnerId()) || !resource.getCode().equals(call.scope()+"."+call.definition())
                    || resource.getVersionNo()!=call.revision() || !grant.getScope().equals(call.scope())
                    || !"local".equals(grant.getOrigin()) || !"private".equals(grant.getDataScope())
                    || !"READ_ONLY".equals(grant.getApprovalMode()) || grant.getRevokedAt()!=null
                    || !grant.getExpiresAt().isAfter(Instant.now()) || grant.getUsedCalls()>=grant.getMaxCalls())
                throw new AccessDeniedException("Grant unavailable");
            grant.setUsedCalls(grant.getUsedCalls()+1);
            grant.setVersion(grant.getVersion()+1);
            recordPlan(owner,grant.getId(),resource.getId(),call.key(),Map.of("revision",call.revision()),
                    Map.of("status","ACCEPTED","runId",Long.toString(runId)));
        }
    }

    /** 一次锁定本轮渲染额度，未选中的分支不产生调用。 */
    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public java.util.function.BiPredicate<String,String> renderer(long owner, long grantId, long definition,
                                                                 int revision, long runId) {
        var resource = capabilities.findByOwnerIdAndCodeAndVersionNo(owner,"creative.render."+definition,revision)
                .orElseThrow();
        var grant = grants.findLockedByOwnerIdAndId(owner,grantId).orElseThrow();
        return (job,template) -> {
            if (!resource.getId().equals(grant.getResourceId()) || !"creative.render".equals(grant.getScope())
                    || !"local".equals(grant.getOrigin()) || !"private".equals(grant.getDataScope())
                    || !"READ_ONLY".equals(grant.getApprovalMode()) || grant.getRevokedAt()!=null
                    || !grant.getExpiresAt().isAfter(Instant.now()) || grant.getUsedCalls()>=grant.getMaxCalls())
                return false;
            grant.setUsedCalls(grant.getUsedCalls()+1);
            grant.setVersion(grant.getVersion()+1);
            recordPlan(owner,grantId,resource.getId(),"render:"+job,Map.of("template",template,"runId",Long.toString(runId)),
                    Map.of("status","ACCEPTED","jobId",job));
            return true;
        };
    }

    /** 在同一推进事务内复用授权行锁，每次调用前单独校验余额与有效期。 */
    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public java.util.function.BiFunction<String, String, java.util.Map<String, Object>> transcriber(
            long owner, long grantId, long definition, int revision, long runId) {
        var capability = capabilities.findByOwnerIdAndCodeAndVersionNo(owner, "asr.transcribe." + definition, revision)
                .orElseThrow();
        var grant = grants.findLockedByOwnerIdAndId(owner, grantId).orElseThrow();
        return (node, audioId) -> {
            if (!capability.getId().equals(grant.getResourceId()) || !"asr.transcribe".equals(grant.getScope())
                    || !"local".equals(grant.getOrigin()) || !"private".equals(grant.getDataScope())
                    || !"READ_ONLY".equals(grant.getApprovalMode()) || grant.getRevokedAt() != null
                    || !grant.getExpiresAt().isAfter(Instant.now()) || grant.getUsedCalls() >= grant.getMaxCalls())
                throw new AccessDeniedException("Transcription unavailable");
            grant.setUsedCalls(grant.getUsedCalls() + 1);
            grant.setVersion(grant.getVersion() + 1);
            var output = transforms.stream().filter(t -> t.ref().equals("asr.transcribe@1"))
                    .findFirst().orElseThrow(() -> new AccessDeniedException("Provider unavailable")).apply(owner,audioId);
            // 逻辑节点和运行号构成稳定的调用键，图锁与唯一键共同防止重复记账。
            recordPlan(owner, grantId, capability.getId(), "asr:" + runId + ":" + node,
                    java.util.Map.of("audioId", audioId), output);
            return output;
        };
    }

    private void recordPlan(long owner, long grant, long capability, String key, Object input, Object output) {
        var row = new CapabilityInvocationEntity();
        row.setOwnerId(owner);
        row.setGrantId(grant);
        row.setCapabilityId(capability);
        row.setIdempotencyKey(key);
        row.setInput(JSON.writeValueAsString(input));
        row.setOutput(JSON.writeValueAsString(output));
        invocations.save(row);
    }

    /** 仅允许当前账户的内置只读能力，拒绝使用写入或其他授权绕过审批。 */
    @Override
    public InvocationResult invoke(Long capabilityId, String key, JsonNode input) {
        if (key == null || key.isBlank() || key.length() > 128 || input == null)
            throw new IllegalArgumentException("Invalid invocation");
        var owner = owners.currentId();
        var capability = capabilities.findByIdAndOwnerId(capabilityId, owner)
                .filter(row -> row.getVersionNo() == 1 && BuiltinTool.catalog().containsKey(row.getCode()))
                .orElseThrow(() -> new AccessDeniedException("Unknown tool"));
        var saved = replay(owner, capabilityId, key, input);
        if (saved != null) return saved;
        var output = BuiltinTool.catalog().get(capability.getCode()).invoke(input);
        // 不在网络请求期间持有账户锁。并发只读请求以首次提交的结果为准。
        return transactions.execute(status -> {
            accounts.findLockedById(owner).orElseThrow();
            var existing = replay(owner, capabilityId, key, input);
            if (existing != null) return existing;
            var row = new CapabilityInvocationEntity();
            row.setOwnerId(owner);
            row.setCapabilityId(capabilityId);
            row.setIdempotencyKey(key);
            row.setInput(input.toString());
            row.setOutput(output.toString());
            return new InvocationResult(invocations.save(row).getId(), output);
        });
    }

    private InvocationResult replay(long owner, Long id, String key, JsonNode input) {
        var saved = invocations.findByOwnerIdAndIdempotencyKey(owner, key).orElse(null);
        if (saved == null) return null;
        if (!id.equals(saved.getCapabilityId()) || saved.getGrantId() != null
                || !input.equals(JSON.readTree(saved.getInput()))) throw new IdempotencyConflict();
        return new InvocationResult(saved.getId(), JSON.readTree(saved.getOutput()));
    }
}
