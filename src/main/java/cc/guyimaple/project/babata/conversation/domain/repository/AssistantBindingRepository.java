package cc.guyimaple.project.babata.conversation.domain.repository;

import cc.guyimaple.project.babata.conversation.domain.entity.AssistantBindingEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

/** 读取当前用户的唯一主助手配置。 */
public interface AssistantBindingRepository extends JpaRepository<AssistantBindingEntity, Long> {
    /** 按认证账户查询固定的内置连接器。 */
    Optional<AssistantBindingEntity> findByOwnerId(Long ownerId);
}
