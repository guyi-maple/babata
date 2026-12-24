package cc.guyimaple.project.babata.capability.domain.repository;

import cc.guyimaple.project.babata.capability.domain.entity.CapabilityEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/** 负责可调用能力的代码和版本的持久化和实体查询。 */
public interface CapabilityRepository extends JpaRepository<CapabilityEntity, Long> {

    /** 用账户与能力标识共同约束直接调用。 */
    Optional<CapabilityEntity> findByIdAndOwnerId(Long id, Long ownerId);

    /** 批量读取账户的同版本内置工具，避免逐个查询。 */
    List<CapabilityEntity> findByOwnerIdAndVersionNoAndCodeIn(Long ownerId, int version, List<String> codes);

    /** 按账户、能力代码和版本定位能力。 */
    Optional<CapabilityEntity> findByOwnerIdAndCodeAndVersionNo(Long ownerId, String code, int version);
}
