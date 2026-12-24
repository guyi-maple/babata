package cc.guyimaple.project.babata.task.domain.repository;

import cc.guyimaple.project.babata.task.domain.enums.TaskState;
import cc.guyimaple.project.babata.task.domain.entity.TaskEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.List;
import org.springframework.data.domain.Pageable;

/** 负责 task 表的账户隔离查询。 */
public interface TaskRepository extends JpaRepository<TaskEntity, Long> {
    /** 按账户和状态分页，标识作为稳定排序键。 */
    List<TaskEntity> findByOwnerIdAndStateInOrderById(Long owner, List<TaskState> states, Pageable page);

    /** 按账户锁定任务，使同一任务的幂等检查和启动串行提交。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<TaskEntity> findLockedByOwnerIdAndId(Long ownerId, Long id);

    /** 仅返回归属当前账户的指定记录。 */
    Optional<TaskEntity> findByOwnerIdAndId(Long ownerId, Long id);
    /** 按最近活动读取最多三个目标匹配项，避免把有歧义的名称当成唯一引用。 */
    List<TaskEntity> findTop3ByOwnerIdAndObjectiveContainingIgnoreCaseOrderByUpdateAtDescIdDesc(Long owner, String objective);


    /** 查询直接绑定指定连接器的任务，停用前展示影响范围。 */
    List<TaskEntity> findByOwnerIdAndExecutorRef(Long owner, String ref);
}
