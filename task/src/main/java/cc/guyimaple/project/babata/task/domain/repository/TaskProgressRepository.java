package cc.guyimaple.project.babata.task.domain.repository;

import cc.guyimaple.project.babata.task.domain.entity.TaskProgressEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

/** 以账户、任务和稳定业务键隔离进度。 */
public interface TaskProgressRepository extends JpaRepository<TaskProgressEntity, Long> {
    /** 查询既有授权、游标或回执，禁止按运行号重复记账。 */
    Optional<TaskProgressEntity> findByOwnerIdAndTaskIdAndBusinessKey(Long owner, Long task, String key);

    /** 在选定命名空间按最近活动查回执，避免加载内联资产内容。 */
    java.util.List<TaskProgressEntity> findTop10ByOwnerIdAndTaskIdAndBusinessKeyStartingWithOrderByUpdateAtDescIdDesc(
            Long owner, Long task, String prefix);
}
