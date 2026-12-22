package cc.guyimaple.project.babata.common.domain.repository;

import cc.guyimaple.project.babata.common.domain.entity.CapabilityEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** 负责可调用能力的代码和版本的持久化和实体查询。 */
public interface CapabilityRepository extends JpaRepository<CapabilityEntity, Long> {

    /** 按账户、能力代码和版本定位能力。 */
    Optional<CapabilityEntity> findByOwnerIdAndCodeAndVersionNo(Long ownerId, String code, int version);
}
