package cc.guyimaple.project.babata.task.domain.repository;

import cc.guyimaple.project.babata.task.domain.entity.GatewayCallEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import java.util.*;

/** 按账户隔离网关请求与回执。 */
public interface GatewayCallRepository extends JpaRepository<GatewayCallEntity, Long> {

    /** 查找同账户同一操作的原始回执。 */
    Optional<GatewayCallEntity> findByOwnerIdAndOperationKey(Long owner, String key);

    /** 读取本人可访问的调用。 */
    Optional<GatewayCallEntity> findByOwnerIdAndId(Long owner, Long id);

    /** 串行确认或保存回执，阻止迟到结果覆盖终态。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<GatewayCallEntity> findLockedByOwnerIdAndId(Long owner, Long id);
    /** 查找需要随旧授权一并取消的运行。 */
    List<GatewayCallEntity> findByOwnerIdAndRefAndRevisionAndStatusAndRunIdIsNotNull(
            Long owner, String ref, long revision, String status);

    /** 发送与等待期间确认调用仍处于可投递状态，取消标记由数据库跨实例共享。 */
    Optional<GatewayCallEntity> findByOwnerIdAndIdAndStatusAndReasonIsNull(Long owner, Long id, String status);
}
