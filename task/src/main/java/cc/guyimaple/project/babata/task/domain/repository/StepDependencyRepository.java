package cc.guyimaple.project.babata.task.domain.repository;

import cc.guyimaple.project.babata.task.domain.entity.StepDependencyEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** 持久化同一运行内的步骤依赖。 */
public interface StepDependencyRepository extends JpaRepository<StepDependencyEntity, Long> {
    /** 在账户内按运行查询同一运行内的步骤依赖。 */
    List<StepDependencyEntity> findByOwnerIdAndRunId(Long ownerId, Long runId);
}
