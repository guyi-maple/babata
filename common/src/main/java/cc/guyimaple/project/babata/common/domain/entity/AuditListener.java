package cc.guyimaple.project.babata.common.domain.entity;

import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;

import java.time.Instant;

/** 为继承 SuperEntity 的记录维护创建和更新时间。 */
public class AuditListener {

    /** 插入时保留导入的创建时间，并为当前对象提供数据库默认更新时间。 */
    @PrePersist
    public void initialize(SuperEntity entity) {
        if (entity.getCreateAt() == null) {
            entity.setCreateAt(Instant.now());
        }
        entity.setUpdateAt(entity.getCreateAt());
    }

    /** 在持久化修改前刷新更新时间。 */
    @PreUpdate
    public void touch(SuperEntity entity) {
        entity.setUpdateAt(Instant.now());
    }
}
