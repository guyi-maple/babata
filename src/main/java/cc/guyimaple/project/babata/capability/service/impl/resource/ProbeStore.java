package cc.guyimaple.project.babata.capability.service.impl.resource;

import cc.guyimaple.project.babata.capability.driver.resource.DirectPolicy;
import cc.guyimaple.project.babata.capability.domain.entity.resource.ResourceEntity;
import cc.guyimaple.project.babata.capability.domain.entity.resource.ResourceHealthEntity;
import cc.guyimaple.project.babata.common.exception.ResourceConflict;
import cc.guyimaple.project.babata.capability.domain.repository.resource.ResourceHealthRepository;
import cc.guyimaple.project.babata.capability.domain.repository.resource.ResourceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.*;

/** 仅在探测完成后开启短事务，按执行位置和配置修订保存健康状态。 */
@Component
@RequiredArgsConstructor
class ProbeStore {
    private final ResourceRepository resources;
    private final ResourceHealthRepository health;

    private final DirectPolicy policy;

    Map<String, Object> current(ResourceEntity row) {
        return health.findByOwnerIdAndResourceIdAndExecutorId(row.getOwnerId(), row.getId(), policy.executorId())
                .filter(h -> h.getResourceRevision() == row.getRevision()).map(this::view)
                .orElseGet(() -> Map.of("executor", policy.executorId(), "status", "UNKNOWN"));
    }

    @Transactional
    Map<String, Object> save(ResourceEntity row, long accessRevision, Instant started, String error, List<String> tools) {
        // 入口变更必然推进父修订，旧探测不能覆盖新配置或更晚发起的结果。
        long owner = row.getOwnerId();
        long id = row.getId();
        resources.findLockedByOwnerIdAndIdAndRevision(owner, id, row.getRevision()).orElseThrow(ResourceConflict::new);
        var result = health.findByOwnerIdAndResourceIdAndExecutorId(owner, id, policy.executorId()).orElseGet(ResourceHealthEntity::new);
        if (result.getCheckedAt() != null && result.getCheckedAt().isAfter(started)) throw new ResourceConflict();
        result.setOwnerId(owner);
        result.setResourceId(id);
        result.setExecutorId(policy.executorId());
        result.setResourceRevision(row.getRevision());
        result.setAccessRevision(accessRevision);
        result.setCheckedAt(started);
        result.setErrorCode(error);
        result.setStatus(error == null ? "READY" : switch (error) {
            case "AUTH_FAILED" -> "AUTH_FAILED";
            case "ACCESS_DENIED", "CANCELLED", "DRIVER_UNAVAILABLE" -> "UNKNOWN";
            default -> "UNREACHABLE";
        });
        var response = view(health.save(result));
        response.put("candidates", tools);
        return response;
    }

    private Map<String, Object> view(ResourceHealthEntity result) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("executor", policy.executorId());
        view.put("status", result.getStatus());
        view.put("revision", result.getResourceRevision());
        view.put("accessRevision", result.getAccessRevision());
        view.put("checkedAt", result.getCheckedAt().toString());
        if (result.getErrorCode() != null) view.put("errorCode", result.getErrorCode());
        return view;
    }
}
