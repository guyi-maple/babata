package cc.guyimaple.project.babata.security.service.impl;

import cc.guyimaple.project.babata.common.domain.repository.PermissionGrantRepository;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import cc.guyimaple.project.babata.security.service.PolicyEngine;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/** 通过授权行锁保护账户资源的调用次数限制。 */
public class PolicyEngineImpl implements PolicyEngine {
    private final PermissionGrantRepository grants;
    private final OwnerContext owners;

    public PolicyEngineImpl(PermissionGrantRepository grants,
            OwnerContext owners) {
        this.grants = grants;
        this.owners = owners;
    }

    /** 锁定授权并检查有效期、范围及剩余额度，成功时递增用量和版本。 */
    @Transactional
    @Override
    public void reserveRead(UUID grantId, String scope, UUID resourceId, String origin, String dataScope) {
        // 持有行锁直至提交，防止两个请求同时消费最后一次额度。
        var grant = grants.findLockedByOwnerIdAndId(owners.currentId(), grantId)
                .orElseThrow(() -> new AccessDeniedException("Permission denied"));
        if (!grant.getScope().equals(scope) || !grant.getResourceId().equals(resourceId)
                || !grant.getOrigin().equals(origin) || !grant.getDataScope().equals(dataScope)
                || !"READ_ONLY".equals(grant.getApprovalMode()) || grant.getRevokedAt() != null
                || !grant.getExpiresAt().isAfter(Instant.now()) || grant.getUsedCalls() >= grant.getMaxCalls()) {
            throw new AccessDeniedException("Permission denied");
        }
        grant.setUsedCalls(grant.getUsedCalls() + 1);
        grant.setVersion(grant.getVersion() + 1);
    }
}
