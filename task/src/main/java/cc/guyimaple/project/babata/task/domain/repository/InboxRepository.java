package cc.guyimaple.project.babata.task.domain.repository;

import cc.guyimaple.project.babata.task.domain.entity.InboxEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;

/** 按消费者记录处理过的事件并保存提前到达的信号。 */
public interface InboxRepository extends JpaRepository<InboxEntity, Long> {
    /** 仅消费一个尚未使用的用户信号，防止相同关联键的后续运行误恢复。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<InboxEntity> findFirstByOwnerIdAndConsumerAndKindAndCorrelationAndConsumedFalseOrderById(
            Long owner, String consumer, String kind, String correlation);

    /** 批量排除消费者已经处理过的消息。 */
    List<InboxEntity> findByConsumerAndEventIdIn(String consumer, List<Long> ids);
}
