package cc.guyimaple.project.babata.task.domain.repository;

import cc.guyimaple.project.babata.task.domain.entity.OutboxEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import java.util.List;
import java.util.Optional;

/** 持久化脱敏事件与投递进度。 */
public interface OutboxRepository extends JpaRepository<OutboxEntity, Long> {
    /** 按写入顺序批量锁定未确认消息，避免并发投递覆盖。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<OutboxEntity> findTop100ByDeliveredFalseOrderByCreateAtAscId();

    /** 按运行序号回放，限制一次读取的事件数量。 */
    List<OutboxEntity> findTop100ByOwnerIdAndRunIdAndEventNoGreaterThanOrderByEventNo(Long owner, Long run, long after);

    /** 读取保留范围的起点以识别过期游标。 */
    Optional<OutboxEntity> findFirstByOwnerIdAndRunIdOrderByEventNo(Long owner, Long run);

    /** 根据关联键提取调用审计记录。 */
    List<OutboxEntity> findByOwnerIdAndCorrelationAndKindStartingWithOrderById(Long owner, String key, String prefix);
}
