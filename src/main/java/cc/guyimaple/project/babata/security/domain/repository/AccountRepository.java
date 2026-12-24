package cc.guyimaple.project.babata.security.domain.repository;

import cc.guyimaple.project.babata.security.domain.entity.AccountEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import java.util.Optional;

/** 负责账户及登录身份的持久化和实体查询。 */
public interface AccountRepository extends JpaRepository<AccountEntity, Long> {

    /** 按主键加写锁，串行处理并发变更。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<AccountEntity> findLockedById(Long id);

    /** 按签发方和用户主体联合定位账户。 */
    Optional<AccountEntity> findByIssuerAndOidcSubject(String issuer, String subject);
}
