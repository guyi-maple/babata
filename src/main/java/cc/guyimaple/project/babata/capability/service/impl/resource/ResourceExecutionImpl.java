package cc.guyimaple.project.babata.capability.service.impl.resource;

import cc.guyimaple.project.babata.capability.driver.resource.DirectConnection;
import cc.guyimaple.project.babata.capability.driver.resource.DirectResolver;
import cc.guyimaple.project.babata.capability.driver.resource.DriverRegistry;
import cc.guyimaple.project.babata.capability.domain.entity.resource.ResourceAccessBindingEntity;
import cc.guyimaple.project.babata.capability.exception.resource.ResourceFailure;
import cc.guyimaple.project.babata.common.exception.ResourceConflict;
import cc.guyimaple.project.babata.capability.domain.repository.resource.CapabilityDefinitionRepository;
import cc.guyimaple.project.babata.capability.domain.repository.resource.ResourceAccessBindingRepository;
import cc.guyimaple.project.babata.capability.domain.repository.resource.ResourceCapabilityBindingRepository;
import cc.guyimaple.project.babata.capability.domain.repository.resource.ResourceRepository;
import cc.guyimaple.project.babata.capability.service.resource.ResourceExecution;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.net.URI;
import java.time.Instant;
import java.util.*;

/** 在短事务中解析冻结引用，事务外使用当前账户的受限凭据直连。 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class ResourceExecutionImpl implements ResourceExecution {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final SchemaRegistry SCHEMAS = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
    private final OwnerContext owners;
    private final ResourceRepository resources;
    private final ResourceAccessBindingRepository accesses;
    private final ResourceCapabilityBindingRepository operations;
    private final CapabilityDefinitionRepository definitions;
    private final TransactionTemplate transactions;
    private final DriverRegistry drivers;
    private final DirectResolver resolver;
    private final ProbeStore probes;
    private final java.util.concurrent.Semaphore slots = new java.util.concurrent.Semaphore(16);

    private DirectSnapshot snapshot(long owner, long id, Long revision, Long capability) {
        return transactions.execute(tx -> {
            var row = resources.findByOwnerIdAndId(owner, id).orElseThrow();
            if (revision != null && revision != row.getRevision()) throw new ResourceFailure("STALE_BINDING");
            if (!"ENABLED".equals(row.getState())) {
                if (capability != null) throw new ResourceFailure("RESOURCE_DISABLED");
                throw new ResourceConflict();
            }
            var access = accesses.findByOwnerIdAndResourceIdOrderById(owner, id).stream()
                    .filter(ResourceAccessBindingEntity::isEnabled).findFirst().orElseThrow(ResourceConflict::new);
            if (!"DIRECT".equals(access.getMode())) throw new ResourceFailure("UNSUPPORTED_ACCESS_MODE");
            if (capability == null) return new DirectSnapshot(row, access, null, null);
            var operation = operations.findByOwnerIdAndResourceIdOrderById(owner, id).stream()
                    .filter(op -> op.isEnabled() && op.getCapabilityId().equals(capability)).findFirst()
                    .orElseThrow(() -> new ResourceFailure("UNKNOWN_OPERATION"));
            var contract = definitions.findByOwnerIdAndId(owner, capability).orElseThrow();
            return new DirectSnapshot(row, access, operation, contract);
        });
    }

    private DirectConnection connect(DirectSnapshot snapshot) {
        var resource = snapshot.resource();
        var access = snapshot.access();
        var endpoint = JSON.readTree(access.getEndpoint());
        int timeout = JSON.readTree(resource.getConfig()).path("timeoutMs").asInt(5000);
        return resolver.resolve(access.getDriverKey(), URI.create(endpoint.get("url").asString()),
                access.getCredentialRef(), Math.clamp(timeout, 100, 60000));
    }

    private boolean active(DirectSnapshot snapshot) {
        var resource = snapshot.resource();
        return resources.findByOwnerIdAndIdAndRevisionAndState(resource.getOwnerId(), resource.getId(),
                resource.getRevision(), "ENABLED").isPresent();
    }

    /** 登录用户只能在本账户的当前入口执行无副作用的探测。 */
    @Override
    public Map<String, Object> probe(long resourceId) {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken))
            throw new AccessDeniedException("需要用户身份");
        var snapshot = snapshot(owners.currentId(), resourceId, null, null);
        var started = Instant.now();
        List<String> tools = List.of();
        String error = null;
        try {
            var driver = drivers.driver(snapshot.access().getDriverKey());
            try (var connection = connect(snapshot)) {
                tools = connection.run(() -> active(snapshot), () -> driver.probe(connection));
            }
        } catch (ResourceFailure failure) {
            error = failure.getMessage();
        }
        return probes.save(snapshot.resource(), snapshot.access().getRevision(), started, error, tools);
    }

    /** 检查已授权主体、绑定、输入和输出，不在控制器或模型回调中直接暴露。 */
    @Override
    public JsonNode invoke(long ownerId, long resourceId, long revision, long capabilityId, JsonNode input) {
        return dispatch(ownerId, resourceId, revision, capabilityId, input, null);
    }

    /** 限制同时在途的资源调用，受控写操作只接受网关的实时授权检查。 */
    @Override
    public JsonNode dispatch(long ownerId, long resourceId, long revision, long capabilityId, JsonNode input,
                             java.util.function.BooleanSupplier authorized) {
        if (!slots.tryAcquire()) throw new ResourceFailure("BUSY");
        try {
            return execute(ownerId, resourceId, revision, capabilityId, input, authorized);
        } finally {
            slots.release();
        }
    }

    private JsonNode execute(long ownerId, long resourceId, long revision, long capabilityId, JsonNode input,
                             java.util.function.BooleanSupplier authorized) {
        if (owners.currentId() != ownerId) throw new AccessDeniedException("账户不匹配");
        var snapshot = snapshot(ownerId, resourceId, revision, capabilityId);
        var contract = snapshot.contract();
        if (authorized == null && (!"READ".equals(contract.getEffect()) || "HIGH".equals(contract.getRisk())))
            throw new ResourceFailure("ACCESS_DENIED");
        if (input == null || !input.isObject() || !SCHEMAS.getSchema(JSON.readTree(contract.getInputSchema())).validate(input).isEmpty())
            throw new ResourceFailure("INVALID_INPUT");
        var args = arguments(input, JSON.readTree(snapshot.operation().getMapping()));
        var driver = drivers.driver(snapshot.access().getDriverKey());
        try (var connection = connect(snapshot)) {
            var output = connection.run(() -> active(snapshot) && (authorized == null || authorized.getAsBoolean()),
                    () -> driver.invoke(connection, snapshot.operation().getOperation(), args));
            if (!SCHEMAS.getSchema(JSON.readTree(contract.getOutputSchema())).validate(output).isEmpty())
                throw new ResourceFailure("INVALID_OUTPUT");
            return output;
        }
    }

    private JsonNode arguments(JsonNode input, JsonNode mapping) {
        var result = JSON.createObjectNode();
        // 动态额外字段也不能覆盖已改名参数或受控常量。
        for (var entry : input.properties()) {
            String name = mapping.path("rename").path(entry.getKey()).asString(entry.getKey());
            if (result.has(name)) throw new ResourceFailure("INVALID_INPUT");
            result.set(name, entry.getValue());
        }
        for (var entry : mapping.path("constants").properties()) {
            if (result.has(entry.getKey())) throw new ResourceFailure("INVALID_INPUT");
            result.set(entry.getKey(), entry.getValue());
        }
        return result;
    }
}
