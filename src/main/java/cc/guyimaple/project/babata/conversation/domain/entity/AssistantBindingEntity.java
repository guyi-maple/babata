package cc.guyimaple.project.babata.conversation.domain.entity;

import cc.guyimaple.project.babata.common.domain.entity.AuditListener;
import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 保存本账户新建 Babata 会话使用的内置版本连接器。 */
@Data
@Entity
@Table(name = "assistant_binding")
@EntityListeners(AuditListener.class)
@EqualsAndHashCode(callSuper = true)
public class AssistantBindingEntity extends SuperEntity {
    private Long ownerId;
    private Long connectorId;
}
