package cc.guyimaple.project.babata.capability.service.impl.resource;

import cc.guyimaple.project.babata.capability.driver.resource.DriverRegistry;
import cc.guyimaple.project.babata.capability.domain.entity.resource.CapabilityDefinitionEntity;
import cc.guyimaple.project.babata.capability.domain.entity.resource.ResourceAccessBindingEntity;
import cc.guyimaple.project.babata.capability.domain.entity.resource.ResourceCapabilityBindingEntity;
import cc.guyimaple.project.babata.capability.domain.entity.resource.ResourceDefinitionEntity;
import cc.guyimaple.project.babata.capability.domain.entity.resource.ResourceEntity;
import cc.guyimaple.project.babata.common.exception.ResourceConflict;
import cc.guyimaple.project.babata.common.pagination.OffsetPage;
import cc.guyimaple.project.babata.capability.domain.repository.resource.CapabilityDefinitionRepository;
import cc.guyimaple.project.babata.capability.domain.repository.resource.ResourceAccessBindingRepository;
import cc.guyimaple.project.babata.capability.domain.repository.resource.ResourceCapabilityBindingRepository;
import cc.guyimaple.project.babata.capability.domain.repository.resource.ResourceDefinitionRepository;
import cc.guyimaple.project.babata.capability.domain.repository.resource.ResourceRepository;
import cc.guyimaple.project.babata.capability.service.resource.ResourceService;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import lombok.RequiredArgsConstructor;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

import static cc.guyimaple.project.babata.capability.service.impl.resource.ResourceValidation.*;

/** 以资源为并发控制单元，在同一事务维护入口、操作和启用条件。 */
@Service
@Transactional
@RequiredArgsConstructor
public class ResourceServiceImpl implements ResourceService {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final OwnerContext owners;
    private final ResourceDefinitionRepository types;
    private final CapabilityDefinitionRepository capabilities;
    private final ResourceRepository resources;
    private final ResourceAccessBindingRepository accesses;
    private final ResourceCapabilityBindingRepository bindings;
    private final DriverRegistry drivers;
    private final ProbeStore probes;
    private final cc.guyimaple.project.babata.capability.service.resource.ResourcePublication publications;

    private long owner() {
        // 后台任务身份不继承账户配置权。
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken))
            throw new AccessDeniedException("需要用户身份");
        return owners.currentId();
    }

    private int version(JsonNode body) {
        var value = body.path("version");
        check(value.isIntegralNumber() && value.canConvertToInt() && value.asInt() > 0, "version");
        return value.asInt();
    }

    private Map<String, Object> typeView(ResourceDefinitionEntity d) {
        return Map.of("id", d.getId().toString(), "typeKey", d.getTypeKey(), "version", d.getVersionNo(),
                "allowedDrivers", JSON.readTree(d.getAllowedDrivers()), "configSchema", JSON.readTree(d.getConfigSchema()), "state", d.getState());
    }

    private Map<String, Object> capabilityView(CapabilityDefinitionEntity d) {
        return Map.of("id", d.getId().toString(), "capabilityKey", d.getCapabilityKey(), "version", d.getVersionNo(),
                "description", d.getDescription(), "inputSchema", JSON.readTree(d.getInputSchema()), "outputSchema", JSON.readTree(d.getOutputSchema()),
                "effect", d.getEffect(), "risk", d.getRisk(), "state", d.getState());
    }

    private <T> Specification<T> definitionFilter(String field, Map<String, String> params) {
        long owner = owner();
        return (root, query, cb) -> {
            query.orderBy(cb.asc(root.get("id")));
            var filter = cb.equal(root.get("ownerId"), owner);
            if (params.containsKey(field)) filter = cb.and(filter, cb.equal(root.get(field), params.get(field)));
            if (params.containsKey("version"))
                filter = cb.and(filter, cb.equal(root.get("versionNo"), Integer.parseInt(params.get("version"))));
            return filter;
        };
    }

    private ResourceEntity resource(long id) {
        return resources.findByOwnerIdAndId(owner(), id).orElseThrow();
    }

    private ResourceEntity edit(long id, String expected) {
        var row = resource(id);
        if (!expected.equals(Long.toString(row.getRevision())) && !expected.equals("\"" + row.getRevision() + "\""))
            throw new ResourceConflict();
        if ("ARCHIVED".equals(row.getState())) throw new ResourceConflict();
        // 即使只改子表，也要触发父表的 @Version 比较与递增。
        row.setUpdateAt(Instant.now());
        return row;
    }

    private ResourceDefinitionEntity definition(ResourceEntity row) {
        return types.findByOwnerIdAndId(row.getOwnerId(), row.getDefinitionId()).orElseThrow();
    }

    private void configure(ResourceEntity row, JsonNode body) {
        if (body.has("name") || row.getName() == null) row.setName(text(body, "name"));
        if (body.has("labels")) {
            var labels = object(body, "labels");
            for (var entry : labels.properties()) check(entry.getValue().isString(), "labels");
            row.setLabels(JSON.writeValueAsString(labels));
        }
        if (body.has("config")) row.setConfig(JSON.writeValueAsString(object(body, "config")));
        configuration(JSON.readTree(definition(row).getConfigSchema()), JSON.readTree(row.getConfig()));
    }

    private Map<String, Object> summary(ResourceEntity row) {
        return Map.of("id", row.getId().toString(), "name", row.getName(), "state", row.getState(),
                "revision", row.getRevision(), "definitionId", row.getDefinitionId().toString(), "labels", JSON.readTree(row.getLabels()));
    }

    private ResourceAccessBindingEntity accessOf(ResourceEntity row) {
        return accesses.findByOwnerIdAndResourceIdOrderById(row.getOwnerId(), row.getId())
                .stream().findFirst().orElse(null);
    }

    private List<ResourceCapabilityBindingEntity> operations(ResourceEntity row) {
        return bindings.findByOwnerIdAndResourceIdOrderById(row.getOwnerId(), row.getId());
    }

    private Map<String, Object> operationView(ResourceCapabilityBindingEntity op) {
        return Map.of("capabilityId", op.getCapabilityId().toString(), "operation", op.getOperation(),
                "enabled", op.isEnabled(), "mapping", JSON.readTree(op.getMapping()), "revision", op.getRevision());
    }

    private void validateBindings(ResourceEntity row, ResourceAccessBindingEntity access,
                                  List<ResourceCapabilityBindingEntity> operations) {
        var ops = operations.stream().filter(ResourceCapabilityBindingEntity::isEnabled).toList();
        if (access == null || !access.isEnabled() || ops.isEmpty()) throw new ResourceConflict();
        String key = access.getDriverKey();
        var allowed = JSON.readTree(definition(row).getAllowedDrivers());
        check(allowed.valueStream().anyMatch(v -> key.equals(v.asString())), "driverKey");
        var driver = drivers.descriptor(key);
        check(driver != null, "driverKey");
        // 一次加载所有启用契约，驱动仅检查参数，不探测网络。
        var ids = ops.stream().map(ResourceCapabilityBindingEntity::getCapabilityId).collect(Collectors.toSet());
        var contracts = capabilities.findByOwnerIdAndIdIn(row.getOwnerId(), ids).stream()
                .collect(Collectors.toMap(CapabilityDefinitionEntity::getId, d -> d));
        if (contracts.size() != ids.size()) throw new ResourceConflict();
        var endpoint = JSON.readTree(access.getEndpoint());
        for (var op : ops) {
            var contract = contracts.get(op.getCapabilityId());
            driver.validate(endpoint, op.getOperation(), JSON.readTree(op.getMapping()), contract.getEffect());
        }
    }

    private Map<String, Object> finish(ResourceEntity row) {
        // 在事务内先完成版本竞争，任何启用检查失败都会回滚全部写入。
        resources.flush();
        if ("ENABLED".equals(row.getState())) {
            validateBindings(row, accessOf(row), operations(row));
        }
        return summary(row);
    }

    /** 校验并发布不可变的资源类型版本。 */
    @Override
    public Map<String, Object> defineType(JsonNode body) {
        fields(body, "typeKey", "version", "configSchema", "allowedDrivers");
        var d = new ResourceDefinitionEntity();
        d.setOwnerId(owner());
        d.setTypeKey(key(body, "typeKey"));
        d.setVersionNo(version(body));
        d.setConfigSchema(JSON.writeValueAsString(schema(body, "configSchema")));
        var allowed = body.path("allowedDrivers");
        check(allowed.isArray() && !allowed.isEmpty(), "allowedDrivers");
        var seen = new HashSet<String>();
        for (var item : allowed)
            check(item.isString() && item.asString().matches("[a-zA-Z0-9_.-]{1,64}") && seen.add(item.asString()), "allowedDrivers");
        d.setAllowedDrivers(JSON.writeValueAsString(allowed));
        d.setState("PUBLISHED");
        return typeView(types.save(d));
    }

    /** 按类型键和版本分页读取资源定义。 */
    @Override
    @Transactional(readOnly = true)
    public List<Map<String, Object>> types(Map<String, String> params, int limit, int offset) {
        return types.findAll(definitionFilter("typeKey", params), new OffsetPage(limit, offset))
                .stream().map(this::typeView).toList();
    }

    /** 校验输入输出契约并发布能力版本。 */
    @Override
    public Map<String, Object> defineCapability(JsonNode body) {
        fields(body, "capabilityKey", "version", "description", "inputSchema", "outputSchema", "effect", "risk");
        var d = new CapabilityDefinitionEntity();
        d.setOwnerId(owner());
        d.setCapabilityKey(key(body, "capabilityKey"));
        d.setVersionNo(version(body));
        d.setDescription(text(body, "description"));
        d.setInputSchema(JSON.writeValueAsString(schema(body, "inputSchema")));
        d.setOutputSchema(JSON.writeValueAsString(schema(body, "outputSchema")));
        d.setEffect(text(body, "effect"));
        check(Set.of("READ", "WRITE").contains(d.getEffect()), "effect");
        d.setRisk(body.has("risk") ? text(body, "risk") : "HIGH");
        check(Set.of("LOW", "MEDIUM", "HIGH").contains(d.getRisk()), "risk");
        d.setState("PUBLISHED");
        return capabilityView(capabilities.save(d));
    }

    /** 按能力键和版本分页读取能力定义。 */
    @Override
    @Transactional(readOnly = true)
    public List<Map<String, Object>> capabilities(Map<String, String> params, int limit, int offset) {
        return capabilities.findAll(definitionFilter("capabilityKey", params), new OffsetPage(limit, offset))
                .stream().map(this::capabilityView).toList();
    }

    /** 绑定指定定义并创建资源草稿。 */
    @Override
    public Map<String, Object> create(JsonNode body) {
        fields(body, "definitionId", "name", "config", "labels");
        var row = new ResourceEntity();
        row.setOwnerId(owner());
        row.setDefinitionId(Long.valueOf(text(body, "definitionId")));
        row.setLabels("{}");
        row.setConfig("{}");
        row.setState("DRAFT");
        configure(row, body);
        return summary(resources.save(row));
    }

    /** 按类型、状态、标签和能力筛选账户资源。 */
    @Override
    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(Map<String, String> params, int limit, int offset) {
        long owner = owner();
        Specification<ResourceEntity> spec = (root, query, cb) -> {
            query.orderBy(cb.asc(root.get("id")));
            var filter = cb.equal(root.get("ownerId"), owner);
            if (params.containsKey("state")) filter = cb.and(filter, cb.equal(root.get("state"), params.get("state")));
            // 在数据库分页前完成关联筛选，避免重复资源和页内漏项。
            if (params.containsKey("typeKey")) {
                var sub = query.subquery(Long.class);
                var type = sub.from(ResourceDefinitionEntity.class);
                sub.select(type.get("id")).where(cb.equal(type.get("ownerId"), owner),
                        cb.equal(type.get("typeKey"), params.get("typeKey")));
                filter = cb.and(filter, root.get("definitionId").in(sub));
            }
            if (params.containsKey("capabilityId")) {
                var sub = query.subquery(Long.class);
                var op = sub.from(ResourceCapabilityBindingEntity.class);
                sub.select(op.get("resourceId")).where(cb.equal(op.get("ownerId"), owner),
                        cb.equal(op.get("capabilityId"), Long.valueOf(params.get("capabilityId"))));
                filter = cb.and(filter, root.get("id").in(sub));
            }
            for (var entry : params.entrySet()) {
                if (entry.getKey().startsWith("label.")) {
                    var label = cb.function("jsonb_extract_path_text", String.class, root.get("labels"),
                            cb.literal(entry.getKey().substring(6)));
                    filter = cb.and(filter, cb.equal(label, entry.getValue()));
                }
            }
            return filter;
        };
        return resources.findAll(spec, new OffsetPage(limit, offset)).stream().map(this::summary).toList();
    }

    /** 读取资源详情和配置的绑定。 */
    @Override
    @Transactional(readOnly = true)
    public Map<String, Object> detail(long id) {
        var row = resource(id);
        var view = new LinkedHashMap<>(summary(row));
        view.put("config", JSON.readTree(row.getConfig()));
        var ops = operations(row);
        view.put("capabilities", ops.stream().map(this::operationView).toList());
        var access = accessOf(row);
        if (access != null) {
            var entry = new LinkedHashMap<String, Object>();
            entry.put("mode", access.getMode());
            entry.put("driverKey", access.getDriverKey());
            entry.put("endpoint", JSON.readTree(access.getEndpoint()));
            entry.put("credentialRef", access.getCredentialRef());
            entry.put("enabled", access.isEnabled());
            entry.put("revision", access.getRevision());
            view.put("accessBinding", entry);
        }
        // 管理查询也可离线检查草稿，避免将登记成功误解为已经授权调用。
        try {
            validateBindings(row, access, ops);
            view.put("configurationStatus", "COMPLETE");
        } catch (ResourceConflict incomplete) {
            view.put("configurationStatus", "MISSING_BINDING");
        } catch (IllegalArgumentException incompatible) {
            view.put("configurationStatus", "DRIVER_UNAVAILABLE_OR_INCOMPATIBLE");
        }
        view.put("health", probes.current(row));
        String publication = !ops.isEmpty() && publications.published(id)
                ? "PUBLISHED" : "UNPUBLISHED";
        view.put("publication", publication);
        if (!"PUBLISHED".equals(publication))
            view.put("publicationReason", "NO_ACTIVE_PUBLICATION");
        return view;
    }

    /** 核对修订并更新配置或生命周期。 */
    @Override
    public Map<String, Object> update(long id, String expected, JsonNode body) {
        fields(body, "state", "name", "config", "labels");
        var row = edit(id, expected);
        configure(row, body);
        if (body.has("state")) {
            var state = text(body, "state");
            check(Set.of("ENABLED", "DISABLED").contains(state), "state");
            row.setState(state);
        }
        return finish(row);
    }

    /** 按预期修订归档并保留原始绑定。 */
    @Override
    public Map<String, Object> archive(long id, String expected) {
        var row = edit(id, expected);
        row.setState("ARCHIVED");
        return finish(row);
    }

    /** 核对资源修订后替换访问入口。 */
    @Override
    public Map<String, Object> access(long id, String expected, JsonNode body) {
        fields(body, "mode", "driverKey", "endpoint", "credentialRef", "enabled");
        var row = edit(id, expected);
        var access = accessOf(row);
        if (access == null) {
            access = new ResourceAccessBindingEntity();
            access.setOwnerId(row.getOwnerId());
            access.setResourceId(id);
        }
        check("DIRECT".equals(text(body, "mode")), "mode");
        access.setMode("DIRECT");
        access.setDriverKey(text(body, "driverKey"));
        var endpoint = object(body, "endpoint");
        fields(endpoint, "url", "transport");
        java.net.URI url;
        try {
            url = java.net.URI.create(text(endpoint, "url"));
        } catch (IllegalArgumentException invalid) {
            throw new cc.guyimaple.project.babata.api.exception.InvalidField("endpoint.url");
        }
        check(url.getScheme() != null && url.getHost() != null && url.getUserInfo() == null && url.getQuery() == null && url.getFragment() == null
                && Set.of("http", "https").contains(url.getScheme()) && url.getPort() != 0 && url.getPort() <= 65535,
                "endpoint.url");
        if (endpoint.has("transport")) text(endpoint, "transport");
        access.setEndpoint(JSON.writeValueAsString(endpoint));
        access.setCredentialRef(body.has("credentialRef") ? text(body, "credentialRef") : null);
        access.setEnabled(enabled(body));
        accesses.save(access);
        return finish(row);
    }

    /** 为资源新增或更新指定版本的操作绑定。 */
    @Override
    public Map<String, Object> bind(long id, long capabilityId, String expected, JsonNode body) {
        fields(body, "operation", "mapping", "enabled");
        var row = edit(id, expected);
        var contract = capabilities.findByOwnerIdAndId(row.getOwnerId(), capabilityId).orElseThrow();
        var op = operations(row).stream().filter(o -> o.getCapabilityId().equals(capabilityId))
                .findFirst().orElseGet(ResourceCapabilityBindingEntity::new);
        op.setResourceId(id);
        op.setOwnerId(row.getOwnerId());
        op.setCapabilityId(capabilityId);
        op.setOperation(text(body, "operation"));
        op.setMapping(JSON.writeValueAsString(mapping(body, JSON.readTree(contract.getInputSchema()))));
        op.setEnabled(enabled(body));
        bindings.save(op);
        return finish(row);
    }

    /** 按预期修订移除操作并复核启用条件。 */
    @Override
    public Map<String, Object> unbind(long id, long capabilityId, String expected) {
        var row = edit(id, expected);
        var op = operations(row).stream().filter(o -> o.getCapabilityId().equals(capabilityId)).findFirst().orElseThrow();
        bindings.delete(op);
        return finish(row);
    }
}
