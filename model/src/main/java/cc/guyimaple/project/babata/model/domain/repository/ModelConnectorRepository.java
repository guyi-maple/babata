package cc.guyimaple.project.babata.model.domain.repository;

import cc.guyimaple.project.babata.model.domain.entity.ModelConnectorEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/** 负责模型连接器实例的持久化和实体查询。 */
public interface ModelConnectorRepository extends JpaRepository<ModelConnectorEntity, Long> {

    /** 按所属账户和主键获取模型连接器实例。 */
    Optional<ModelConnectorEntity> findByOwnerIdAndId(Long ownerId, Long id);

    /** 按账户分页读取，按创建时间升序和主键排序。 */
    List<ModelConnectorEntity> findByOwnerIdOrderByCreateAtAscId(Long ownerId, Pageable page);

    /** 在当前账户内按配置名称查找模型。 */
    Optional<ModelConnectorEntity> findByOwnerIdAndName(Long ownerId, String name);
}
