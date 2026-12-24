package cc.guyimaple.project.babata.task.domain.repository;

import cc.guyimaple.project.babata.task.domain.entity.TaskProposalEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import java.util.Optional;

/** 对提案按账户隔离，串行处理修订与提交。 */
public interface TaskProposalRepository extends JpaRepository<TaskProposalEntity, Long> {
    /** 按最近提交时间返回当前账户有任务回执的十个提案。 */
    java.util.List<TaskProposalEntity> findTop10ByOwnerIdAndTaskIdIsNotNullOrderBySubmittedAtDesc(Long ownerId);

    /** 按来源查找已创建的提案，消息重放不再创建。 */
    Optional<TaskProposalEntity> findByOwnerIdAndConversationIdAndMessageId(Long owner, Long conversation, Long message);

    /** 读取当前账户的提案和回执。 */
    Optional<TaskProposalEntity> findByOwnerIdAndId(Long owner, Long id);

    /** 锁定当前提案，保证版本检查与写入原子完成。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<TaskProposalEntity> findLockedByOwnerIdAndId(Long owner, Long id);

    /** 按任务汇集不同会话已确认的操作，保留提案编号。 */
    java.util.List<TaskProposalEntity> findTop10ByOwnerIdAndTaskIdOrderBySubmittedAtDesc(Long owner, Long task);
}
