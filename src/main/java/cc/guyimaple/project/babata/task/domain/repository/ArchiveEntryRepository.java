package cc.guyimaple.project.babata.task.domain.repository;

import cc.guyimaple.project.babata.task.domain.entity.ArchiveEntryEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

/** 仅按账户和原任务读取历史归档。 */
public interface ArchiveEntryRepository extends JpaRepository<ArchiveEntryEntity,Long> {
    /** 按稳定顺序分页读取原始记录。 */
    List<ArchiveEntryEntity> findByOwnerIdAndTaskIdOrderById(Long owner, Long task, Pageable page);
}
