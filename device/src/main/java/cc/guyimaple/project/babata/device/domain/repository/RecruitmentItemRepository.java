package cc.guyimaple.project.babata.device.domain.repository;

import cc.guyimaple.project.babata.device.domain.entity.RecruitmentItemEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;

/** 查询和保存按账户与外部标识去重的岗位、匹配、申请和会话消息。 */
public interface RecruitmentItemRepository extends JpaRepository<RecruitmentItemEntity, Long> {
    /** 按账户返回最近记录。 */
    List<RecruitmentItemEntity> findTop100ByOwnerIdOrderByIdDesc(Long owner);

    /** 批量识别已处理的站点记录。 */
    List<RecruitmentItemEntity> findByOwnerIdAndKindAndExternalIdIn(Long owner, String kind, Collection<String> ids);

    /** 按所属账户锁定审批原文。 */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<RecruitmentItemEntity> findLockedByOwnerIdAndId(Long owner, Long id);

    /** 查询会话中等待确认的消息。 */
    Optional<RecruitmentItemEntity> findFirstByOwnerIdAndThreadIdAndStatus(Long owner, String thread, String status);

    /** 查询运行绑定的写入。 */
    Optional<RecruitmentItemEntity> findByOwnerIdAndRunId(Long owner, Long run);
}
