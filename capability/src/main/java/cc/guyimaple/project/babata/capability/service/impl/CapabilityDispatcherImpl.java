package cc.guyimaple.project.babata.capability.service.impl;

import cc.guyimaple.project.babata.capability.CapabilityDescriptor;
import cc.guyimaple.project.babata.capability.CapabilityProvider;
import cc.guyimaple.project.babata.capability.GrantedCapability;
import cc.guyimaple.project.babata.capability.IdempotencyConflict;
import cc.guyimaple.project.babata.capability.InvocationResult;
import cc.guyimaple.project.babata.capability.MockWeatherProvider;
import cc.guyimaple.project.babata.capability.service.CapabilityDispatcher;
import cc.guyimaple.project.babata.common.domain.entity.CapabilityEntity;
import cc.guyimaple.project.babata.common.domain.entity.CapabilityInvocationEntity;
import cc.guyimaple.project.babata.common.domain.entity.PermissionGrantEntity;
import cc.guyimaple.project.babata.common.domain.repository.AccountRepository;
import cc.guyimaple.project.babata.common.domain.repository.CapabilityInvocationRepository;
import cc.guyimaple.project.babata.common.domain.repository.CapabilityRepository;
import cc.guyimaple.project.babata.common.domain.repository.PermissionGrantRepository;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import cc.guyimaple.project.babata.security.service.PolicyEngine;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;

/** 在同一事务中完成本地只读能力的授权、扣额和结果保存。 */
public class CapabilityDispatcherImpl implements CapabilityDispatcher {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final CapabilityDescriptor WRITE = new CapabilityDescriptor("mock.write", 1,
            "审批后模拟写入", JSON.readTree("{\"type\":\"object\"}"), JSON.readTree("{\"type\":\"object\"}"));
    private static final String SCOPE = "mock.weather.read";
    private final AccountRepository accounts;
    private final CapabilityRepository capabilities;
    private final PermissionGrantRepository grants;
    private final CapabilityInvocationRepository invocations;
    private final OwnerContext owners;
    private final PolicyEngine policy;
    private final CapabilityProvider provider;
    private final CapabilityDescriptor descriptor;
    private final Schema inputSchema;
    private final Schema outputSchema;

    public CapabilityDispatcherImpl(AccountRepository accounts,
            CapabilityRepository capabilities,
            PermissionGrantRepository grants,
            CapabilityInvocationRepository invocations,
            OwnerContext owners,
            PolicyEngine policy) {
        this.accounts = accounts;
        this.capabilities = capabilities;
        this.grants = grants;
        this.invocations = invocations;
        this.owners = owners;
        this.policy = policy;
        this.provider = new MockWeatherProvider();
        this.descriptor = provider.descriptor();
        var registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
        this.inputSchema = registry.getSchema(descriptor.inputSchema());
        this.outputSchema = registry.getSchema(descriptor.outputSchema());
    }

    /** 定位内置能力并筛除过期、撤销或耗尽的授权。 */
    @Override
    public List<GrantedCapability> catalog() {
        return catalogFor(owners.currentId());
    }

    /** 目录按版本区分只读回调和必须审批的写入授权。 */
    @Override
    public List<GrantedCapability> catalogFor(long owner) {
        return java.util.stream.Stream.concat(available(owner, descriptor).stream(), available(owner, WRITE).stream()).toList();
    }

    private List<GrantedCapability> available(Long owner, CapabilityDescriptor descriptor) {
        return capabilities.findByOwnerIdAndCodeAndVersionNo(owner, descriptor.code(), descriptor.version())
                .map(capability -> available(owner, capability.getId(), descriptor)).orElseGet(List::of);
    }

    private List<GrantedCapability> available(Long owner, Long id, CapabilityDescriptor descriptor) {
        // 一次加载该资源的授权后筛选剩余额度。
        return grants.findByOwnerIdAndResourceId(owner, id).stream()
                .filter(grant -> (descriptor == WRITE ? validWrite(grant, id) : active(grant, id)) && grant.getUsedCalls() < grant.getMaxCalls())
                .map(grant -> new GrantedCapability(id, grant.getId(), descriptor)).toList();
    }

    private boolean validWrite(PermissionGrantEntity grant, Long id) {
        return grant.getResourceId().equals(id) && "mock.write".equals(grant.getScope())
                && "local".equals(grant.getOrigin()) && "private".equals(grant.getDataScope())
                && "REQUIRED".equals(grant.getApprovalMode()) && grant.getRevokedAt() == null
                && grant.getExpiresAt().isAfter(Instant.now());
    }

    private boolean active(PermissionGrantEntity grant, Long id) {
        return grant.getResourceId().equals(id) && SCOPE.equals(grant.getScope())
                && "local".equals(grant.getOrigin()) && "public".equals(grant.getDataScope())
                && "READ_ONLY".equals(grant.getApprovalMode()) && grant.getRevokedAt() == null
                && grant.getExpiresAt().isAfter(Instant.now());
    }

    /** 锁定账户并复用有效授权，必要时创建一小时的只读额度。 */
    @Transactional
    @Override
    public GrantedCapability enableMockWeather() {
        return enable(descriptor);
    }

    /** 锁定账户并复用仍有额度的模拟写权限。 */
    @Transactional
    @Override
    public GrantedCapability enableMockWrite() {
        return enable(WRITE);
    }

    private GrantedCapability enable(CapabilityDescriptor descriptor) {
        var owner = owners.currentId();
        // 能力尚不存在时没有可锁的能力行，锁住账户以避免重复开通。
        accounts.findLockedById(owner).orElseThrow();
        var capability = capabilities.findByOwnerIdAndCodeAndVersionNo(owner, descriptor.code(), descriptor.version())
                .orElseGet(() -> {
                    var created = new CapabilityEntity();
                    created.setOwnerId(owner);
                    created.setCode(descriptor.code());
                    created.setVersionNo(descriptor.version());
                    return capabilities.save(created);
                });
        var id = capability.getId();
        var existing = available(owner, id, descriptor);
        if (!existing.isEmpty()) return existing.getFirst();
        var grant = new PermissionGrantEntity();
        grant.setOwnerId(owner);
        grant.setResourceId(id);
        grant.setScope(descriptor == WRITE ? "mock.write" : SCOPE);
        grant.setOrigin("local");
        grant.setDataScope(descriptor == WRITE ? "private" : "public");
        grant.setApprovalMode(descriptor == WRITE ? "REQUIRED" : "READ_ONLY");
        grant.setExpiresAt(Instant.now().plusSeconds(3600));
        grant.setMaxCalls(20);
        return new GrantedCapability(id, grants.save(grant).getId(), descriptor);
    }

    /** 各版本的本地能力独立授权，禁止通过普通天气接口调用。 */
    @Override
    @Transactional
    public long registerPlan(long definition, int revision, boolean team) {
        var owner = owners.currentId();
        var scope = team ? "team.invoke" : "asr.transcribe";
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

    /** 复用只读权限引擎，调用记录只引用团队版本和已持久化的运行。 */
    @Override
    @Transactional
    public void acceptTeam(long grantId, long definition, int revision, long runId) {
        var owner = owners.currentId();
        var capability = capabilities.findByOwnerIdAndCodeAndVersionNo(owner, "team.invoke." + definition, revision)
                .orElseThrow();
        policy.reserveRead(grantId, "team.invoke", capability.getId(), "local", "private");
        recordPlan(owner, grantId, capability.getId(), "team:" + runId, java.util.Map.of("revision", revision),
                java.util.Map.of("status", "ACCEPTED", "runId", Long.toString(runId)));
    }

    /** 在同一推进事务内复用授权行锁，每次模拟调用前单独校验余额与有效期。 */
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
            var output = java.util.Map.<String, Object>of("artifactId", "mock-transcript:" + audioId,
                    "text", "模拟转写 " + audioId);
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

    /** 校验输入并锁定授权，同键重放已存结果或扣额执行并保存。 */
    @Transactional
    @Override
    public InvocationResult invoke(Long capabilityId, Long grantId, String key, JsonNode input) {
        if (key == null || key.isBlank() || key.length() > 128 || input == null || !inputSchema.validate(input).isEmpty()) {
            throw new IllegalArgumentException("Invalid invocation");
        }
        var owner = owners.currentId();
        // 幂等键在账户内唯一，跨授权的同键请求也必须按相同顺序加锁。
        accounts.findLockedById(owner).orElseThrow();
        var grant = grants.findLockedByOwnerIdAndId(owner, grantId)
                .filter(g -> active(g, capabilityId))
                .orElseThrow(() -> new AccessDeniedException("Permission denied"));
        capabilities.findByOwnerIdAndCodeAndVersionNo(owner, descriptor.code(), descriptor.version())
                .filter(c -> c.getId().equals(grant.getResourceId()))
                .orElseThrow(() -> new AccessDeniedException("Permission denied"));
        // 重放也验证授权有效期，但不重复扣减额度。
        var previous = invocations.findByOwnerIdAndIdempotencyKey(owner, key);
        if (previous.isPresent()) {
            var saved = previous.get();
            if (!capabilityId.equals(saved.getCapabilityId()) || !grantId.equals(saved.getGrantId())
                    || !input.equals(JSON.readTree(saved.getInput()))) throw new IdempotencyConflict();
            return new InvocationResult(saved.getId(), JSON.readTree(saved.getOutput()));
        }
        policy.reserveRead(grantId, SCOPE, capabilityId, "local", "public");
        var output = provider.invoke(input);
        if (!outputSchema.validate(output).isEmpty()) throw new IllegalStateException("Invalid provider response");
        var invocation = new CapabilityInvocationEntity();
        invocation.setOwnerId(owner);
        invocation.setCapabilityId(capabilityId);
        invocation.setGrantId(grantId);
        invocation.setIdempotencyKey(key);
        invocation.setInput(input.toString());
        invocation.setOutput(output.toString());
        return new InvocationResult(invocations.save(invocation).getId(), output);
    }
}
