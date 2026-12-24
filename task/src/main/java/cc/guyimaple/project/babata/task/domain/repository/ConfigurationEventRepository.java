package cc.guyimaple.project.babata.task.domain.repository;

import cc.guyimaple.project.babata.task.domain.entity.ConfigurationEventEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

/** 按账户查找不可变的配置事件和来源回执。 */
public interface ConfigurationEventRepository extends JpaRepository<ConfigurationEventEntity,Long> {
    /** 重放时核对用户幂等键或可信的会话消息号。 */
    Optional<ConfigurationEventEntity> findByOwnerIdAndSourceKey(Long owner, String key);

    /** 只读取本人配置的最新修订，避免旧授权再次生效。 */
    Optional<ConfigurationEventEntity> findFirstByOwnerIdAndKindAndNameOrderByRevisionDesc(Long owner, String kind, String name);

    /** 在同一配置内精确读取回退目标。 */
    Optional<ConfigurationEventEntity> findByOwnerIdAndKindAndNameAndRevision(Long owner, String kind, String name, long revision);

    /** 按配置分页读取审计记录，包含已停用版本。 */
    List<ConfigurationEventEntity> findByOwnerIdAndKindAndNameOrderByRevisionDesc(
            Long owner, String kind, String name, org.springframework.data.domain.Pageable page);

    /** 派生查询无法按配置分组取最新完整实体，使用 PostgreSQL 的 DISTINCT ON 利用修订索引。 */
    @org.springframework.data.jpa.repository.Query(value = """
            SELECT DISTINCT ON (kind,name) * FROM configuration_event WHERE owner_id=:owner
            ORDER BY kind,name,revision DESC
            """,nativeQuery = true)
    List<ConfigurationEventEntity> current(@org.springframework.data.repository.query.Param("owner") Long owner);
}
