package cc.guyimaple.project.babata.device.domain.repository;

import cc.guyimaple.project.babata.device.domain.entity.ArtifactEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.*;

/** 持久化私有录音的校验信息与清理期限。 */
public interface ArtifactRepository extends JpaRepository<ArtifactEntity, Long> {
    /** 按会议取唯一录音。 */
    Optional<ArtifactEntity> findByOwnerIdAndMeetingId(Long owner, Long meeting);

    /** 批量读取会议资产。 */
    List<ArtifactEntity> findByOwnerIdAndMeetingIdIn(Long owner, List<Long> ids);

    /** 锁定待清理的上传。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<ArtifactEntity> findFirstByCleanupAtLessThanEqualOrderByCleanupAt(Instant now);
}
