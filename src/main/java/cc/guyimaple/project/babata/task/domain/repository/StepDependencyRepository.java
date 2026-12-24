package cc.guyimaple.project.babata.task.domain.repository;

import cc.guyimaple.project.babata.task.domain.entity.StepDependencyEntity;
import org.springframework.data.jpa.repository.JpaRepository;

/** 持久化同一运行内的步骤依赖。 */
public interface StepDependencyRepository extends JpaRepository<StepDependencyEntity, Long> {
}
