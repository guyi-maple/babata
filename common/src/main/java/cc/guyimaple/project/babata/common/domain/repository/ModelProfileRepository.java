package cc.guyimaple.project.babata.common.domain.repository;

import cc.guyimaple.project.babata.common.domain.entity.ModelProfileEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/** 负责模型参数和提供方引用的持久化和实体查询。 */
public interface ModelProfileRepository extends JpaRepository<ModelProfileEntity, Long> {

    /** 按所属账户和主键获取模型参数和提供方引用。 */
    Optional<ModelProfileEntity> findByOwnerIdAndId(Long ownerId, Long id);

    /** 按账户分页读取，按创建时间升序和主键排序。 */
    List<ModelProfileEntity> findByOwnerIdOrderByCreateAtAscId(Long ownerId, Pageable page);

    /** 在当前账户内按配置名称查找模型。 */
    Optional<ModelProfileEntity> findByOwnerIdAndName(Long ownerId, String name);
}
