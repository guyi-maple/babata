package cc.guyimaple.project.babata.common.domain.repository;

import cc.guyimaple.project.babata.common.domain.entity.CapabilityInvocationEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 负责幂等调用的输入和结果的持久化和实体查询。 */
public interface CapabilityInvocationRepository extends JpaRepository<CapabilityInvocationEntity, UUID> {

    /** 按账户读取全部幂等调用的输入和结果。 */
    List<CapabilityInvocationEntity> findByOwnerId(UUID ownerId);

    /** 按账户和幂等键查询可重放的调用。 */
    Optional<CapabilityInvocationEntity> findByOwnerIdAndIdempotencyKey(UUID ownerId, String key);

    /** 按授权标识核验调用记录。 */
    List<CapabilityInvocationEntity> findByGrantId(UUID grantId);
}
