package cc.guyimaple.project.babata.common.domain.repository;

import cc.guyimaple.project.babata.common.domain.entity.ModelProviderEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 负责模型提供方及密钥别名的持久化和实体查询。 */
public interface ModelProviderRepository extends JpaRepository<ModelProviderEntity, UUID> {

    /** 按所属账户和主键获取模型提供方及密钥别名。 */
    Optional<ModelProviderEntity> findByOwnerIdAndId(UUID ownerId, UUID id);

    /** 按账户分页读取，按创建时间升序和主键排序。 */
    List<ModelProviderEntity> findByOwnerIdOrderByCreatedAtAscId(UUID ownerId, Pageable page);
}
