package cc.guyimaple.project.babata.task.domain.repository;

import cc.guyimaple.project.babata.task.domain.entity.TaskRevisionEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

/** 账户隔离的任务修订日志。 */
public interface TaskRevisionRepository extends JpaRepository<TaskRevisionEntity, Long> {
    /** 读取最近十次修改，用于展示触发条件的变化。 */
    List<TaskRevisionEntity> findTop10ByOwnerIdAndTaskIdOrderByRevisionDesc(Long owner, Long task);
}
