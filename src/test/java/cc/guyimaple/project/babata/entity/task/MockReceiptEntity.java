package cc.guyimaple.project.babata.entity.task;

import cc.guyimaple.project.babata.entity.common.AuditListener;
import cc.guyimaple.project.babata.entity.common.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 保存模拟提供方的业务回执，供超时后按调用号对账。 */
@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@EntityListeners(AuditListener.class)
@Table(name = "mock_receipt")
public class MockReceiptEntity extends SuperEntity {
    private Long invocationId;
    private String businessKey;
    private String result;
}
