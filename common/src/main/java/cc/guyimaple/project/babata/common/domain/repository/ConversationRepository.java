package cc.guyimaple.project.babata.common.domain.repository;

import cc.guyimaple.project.babata.common.domain.entity.ConversationEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 负责会话绑定的智能体版本和轮次计数的持久化和实体查询。 */
public interface ConversationRepository extends JpaRepository<ConversationEntity, UUID> {

    /** 按所属账户和主键加写锁，串行处理并发变更。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<ConversationEntity> findLockedByOwnerIdAndId(UUID ownerId, UUID id);

    /** 按所属账户和主键获取会话绑定的智能体版本和轮次计数。 */
    Optional<ConversationEntity> findByOwnerIdAndId(UUID ownerId, UUID id);

    /** 按账户分页读取，按更新时间降序和主键排序。 */
    List<ConversationEntity> findByOwnerIdOrderByUpdatedAtDescId(UUID ownerId, Pageable page);
}
