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
