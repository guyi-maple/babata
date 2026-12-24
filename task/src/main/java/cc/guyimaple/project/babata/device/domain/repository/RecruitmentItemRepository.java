package cc.guyimaple.project.babata.device.domain.repository;

import cc.guyimaple.project.babata.device.domain.entity.RecruitmentItemEntity;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/** 复用 P3 岗位与会话记录，按任务隔离导入数据。 */
public interface RecruitmentItemRepository extends JpaRepository<RecruitmentItemEntity, Long> {
    /** 批量读取同一任务的匹配证据、待审消息及历史回执。 */
    List<RecruitmentItemEntity> findByOwnerIdAndTaskIdOrderById(Long owner, Long task);
}
