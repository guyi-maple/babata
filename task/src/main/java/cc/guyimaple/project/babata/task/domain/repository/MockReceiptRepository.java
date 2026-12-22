package cc.guyimaple.project.babata.task.domain.repository;

import cc.guyimaple.project.babata.task.domain.entity.MockReceiptEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** 保存模拟提供方的业务回执，供超时后按调用号对账。 */
public interface MockReceiptRepository extends JpaRepository<MockReceiptEntity, Long> {
    /** 查询既有回执，禁止通过再次提交写请求探测结果。 */
    Optional<MockReceiptEntity> findByInvocationId(Long id);
}
