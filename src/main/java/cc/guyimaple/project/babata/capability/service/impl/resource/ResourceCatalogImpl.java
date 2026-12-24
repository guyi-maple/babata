package cc.guyimaple.project.babata.capability.service.impl.resource;

import cc.guyimaple.project.babata.capability.driver.resource.DriverRegistry;
import cc.guyimaple.project.babata.capability.web.response.CapabilityCandidate;
import cc.guyimaple.project.babata.capability.domain.dto.CapabilityPolicy;
import cc.guyimaple.project.babata.capability.domain.dto.ResourceTarget;
import cc.guyimaple.project.babata.capability.domain.entity.resource.CapabilityDefinitionEntity;
import cc.guyimaple.project.babata.capability.domain.entity.resource.ResourceAccessBindingEntity;
import cc.guyimaple.project.babata.capability.domain.entity.resource.ResourceCapabilityBindingEntity;
import cc.guyimaple.project.babata.capability.domain.entity.resource.ResourceEntity;
import cc.guyimaple.project.babata.capability.provider.CapabilityBinding;
import cc.guyimaple.project.babata.capability.domain.repository.resource.CapabilityDefinitionRepository;
import cc.guyimaple.project.babata.capability.domain.repository.resource.ResourceAccessBindingRepository;
import cc.guyimaple.project.babata.capability.domain.repository.resource.ResourceCapabilityBindingRepository;
import cc.guyimaple.project.babata.capability.domain.repository.resource.ResourceRepository;
import cc.guyimaple.project.babata.capability.service.resource.ResourceCatalog;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 仅将已启用且存在可执行驱动的资源投影为账户内候选。 */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class ResourceCatalogImpl implements ResourceCatalog {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final OwnerContext owners;
    private final ResourceRepository resources;
    private final ResourceAccessBindingRepository accesses;
    private final ResourceCapabilityBindingRepository bindings;
    private final CapabilityDefinitionRepository definitions;
    private final DriverRegistry drivers;
    private final cc.guyimaple.project.babata.capability.driver.resource.DirectPolicy deployment;

    /** 资源归属检查独立于发布状态，允许尚未发布时返回空目录。 */
    public void requireOwned(long id) {
        resources.findByOwnerIdAndId(owners.currentId(), id).orElseThrow();
    }

    /** 分批加载关联，入口、声明和驱动缺一时排除对应操作。 */
    public List<CapabilityCandidate> candidates() {
        long owner = owners.currentId();
        var rows = resources.findByOwnerIdAndStateOrderById(owner, "ENABLED").stream()
                .collect(Collectors.toMap(ResourceEntity::getId, Function.identity()));
        if (rows.isEmpty()) return List.of();
        var ops = bindings.findByOwnerIdAndResourceIdInAndEnabledTrueOrderById(owner, rows.keySet());
        if (ops.isEmpty()) return List.of();
        var ids = ops.stream().map(ResourceCapabilityBindingEntity::getCapabilityId).collect(Collectors.toSet());
        var contracts = definitions.findByOwnerIdAndIdIn(owner, ids).stream()
                .collect(Collectors.toMap(CapabilityDefinitionEntity::getId, Function.identity()));
        var entries = accesses.findByOwnerIdAndResourceIdInAndEnabledTrue(owner, rows.keySet()).stream()
                .collect(Collectors.toMap(ResourceAccessBindingEntity::getResourceId, Function.identity()));
        var result = new ArrayList<CapabilityCandidate>();
        for (var op : ops) {
            var entry = entries.get(op.getResourceId());
            var contract = contracts.get(op.getCapabilityId());
            if (entry == null || contract == null || !"DIRECT".equals(entry.getMode())
                    || !(drivers.descriptor(entry.getDriverKey()) instanceof cc.guyimaple.project.babata.capability.driver.resource.DirectDriver))
                continue;
            result.add(candidate(rows.get(op.getResourceId()), entry, op, contract));
        }
        return result;
    }

    private CapabilityCandidate candidate(ResourceEntity row, ResourceAccessBindingEntity entry,
                                          ResourceCapabilityBindingEntity op, CapabilityDefinitionEntity contract) {
        String key = contract.getCapabilityKey() + "@" + contract.getVersionNo();
        String id = row.getId().toString();
        String ref = "resource/" + id + "/" + key;
        boolean read = "READ".equals(contract.getEffect());
        int timeout = Math.clamp(JSON.readTree(row.getConfig()).path("timeoutMs").asInt(5000), 100, 60000);
        var policy = new CapabilityPolicy("resource", id, List.of(), read ? "READ_ONLY" : "SIDE_EFFECT",
                contract.getRisk(), List.of(), "SYNC", (timeout + 999) / 1000 + 1, false, false, false, "REPLAY_RECEIPT");
        var input = drivers.driver(entry.getDriverKey()).inputSchema(JSON.readTree(contract.getInputSchema()));
        var output = JSON.readTree(contract.getOutputSchema());
        // 入口与凭据版本只进入摘要，不通过目录或计划下发。
        var binding = CapabilityBinding.digest(row.getOwnerId(), ref, row.getDefinitionId(), row.getRevision(),
                contract.getId(), input, output, policy, entry.getRevision(), entry.getDriverKey(), entry.getCredentialRef(),
                op.getRevision(), op.getOperation(), op.getMapping(), deployment.executorId());
        return new CapabilityCandidate(ref, "RESOURCE", row.getName(), contract.getDescription(), input, output,
                "AVAILABLE", List.of(), null, null, null, null, policy, binding, "UNPUBLISHED",
                new ResourceTarget(id, contract.getId().toString(), row.getRevision()));
    }
}
