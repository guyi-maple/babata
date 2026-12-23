package cc.guyimaple.project.babata.device.domain.repository;

import cc.guyimaple.project.babata.device.domain.entity.MeetingRecordEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.*;

/** 持久化会议链路、转写分段、预览和发布回执。 */
public interface MeetingRecordRepository extends JpaRepository<MeetingRecordEntity, Long> {
    /** 列出当前账户的会议。 */
    List<MeetingRecordEntity> findTop100ByOwnerIdOrderByIdDesc(Long owner);

    /** 锁定一次会议操作。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<MeetingRecordEntity> findLockedByOwnerIdAndId(Long owner, Long id);

    /** 按录音运行定位会议。 */
    Optional<MeetingRecordEntity> findByOwnerIdAndRunId(Long owner, Long run);

    /** 按审批运行定位会议。 */
    Optional<MeetingRecordEntity> findByOwnerIdAndPublicationId(Long owner, Long id);

    /** 领取最早到期的处理步骤。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<MeetingRecordEntity> findFirstByPhaseInAndDueAtLessThanEqualOrderByDueAt(List<String> phases, Instant now);

    /** 查找超过保留期的会议。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<MeetingRecordEntity> findFirstByPhaseNotAndRetentionUntilBeforeOrderByRetentionUntil(String phase, Instant now);
}
