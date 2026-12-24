package cc.guyimaple.project.babata.conversation.domain.repository;

import cc.guyimaple.project.babata.conversation.domain.entity.ConversationTurnEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** 负责会话轮次的幂等键、终态和用量的持久化和实体查询。 */
public interface ConversationTurnRepository extends JpaRepository<ConversationTurnEntity, Long> {

    /** 按账户、会话和运行标识集合批量加载轮次状态与用量。 */
    List<ConversationTurnEntity> findByOwnerIdAndConversationIdAndRunIdIn(Long ownerId, Long conversationId, Set<UUID> runIds);

    /** 在指定账户的会话中按状态筛选轮次，排序和范围由调用方指定。 */
    List<ConversationTurnEntity> findByOwnerIdAndConversationIdAndStatus(
            Long ownerId, Long conversationId, String status, Pageable page);

    /** 在指定账户的会话中按状态锁定轮次，防止重复结算。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<ConversationTurnEntity> findLockedByOwnerIdAndConversationIdAndStatus(Long ownerId, Long conversationId, String status);

    /** 在指定账户的会话中按运行标识锁定轮次，防止重复结算。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<ConversationTurnEntity> findLockedByOwnerIdAndConversationIdAndRunId(Long ownerId, Long conversationId, UUID runId);

    /** 在指定账户的会话中按幂等键读取原始请求对应的轮次。 */
    Optional<ConversationTurnEntity> findByOwnerIdAndConversationIdAndIdempotencyKey(Long ownerId, Long conversationId, String key);
}
