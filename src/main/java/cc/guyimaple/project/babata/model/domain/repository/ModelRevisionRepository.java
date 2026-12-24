package cc.guyimaple.project.babata.model.domain.repository;

import cc.guyimaple.project.babata.model.domain.entity.ModelRevisionEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** 按账户和修订标识读取不可变模型配置。 */
public interface ModelRevisionRepository extends JpaRepository<ModelRevisionEntity, Long> {

    /** 查询当前账户下的指定模型修订。 */
    Optional<ModelRevisionEntity> findByOwnerIdAndId(Long ownerId, Long id);
}
