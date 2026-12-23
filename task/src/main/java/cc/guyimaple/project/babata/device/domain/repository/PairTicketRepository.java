package cc.guyimaple.project.babata.device.domain.repository;

import cc.guyimaple.project.babata.device.domain.entity.PairTicketEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;

/** 查询和保存单次配对票据摘要和使用期限。 */
public interface PairTicketRepository extends JpaRepository<PairTicketEntity, Long> {
    /** 锁定唯一票据以防并发兑换。 */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<PairTicketEntity> findLockedByDigest(String hash);
}
