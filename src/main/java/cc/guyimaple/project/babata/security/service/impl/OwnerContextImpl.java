package cc.guyimaple.project.babata.security.service.impl;

import cc.guyimaple.project.babata.security.auth.TaskAuthentication;
import cc.guyimaple.project.babata.security.domain.entity.AccountEntity;
import cc.guyimaple.project.babata.security.domain.repository.AccountRepository;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 将通过验证的令牌身份映射为唯一的本地账户。 */
public class OwnerContextImpl implements OwnerContext {
    private final AccountRepository accounts;
    private final TransactionTemplate registration;

    public OwnerContextImpl(AccountRepository accounts, PlatformTransactionManager manager) {
        this.accounts = accounts;
        // 首次登录的唯一键竞争必须在独立事务中回滚，避免污染外层业务事务。
        registration = new TransactionTemplate(manager);
        registration.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** 读取认证上下文并按联合键查询，首次注册冲突时复用已提交的账户。 */
    @Override
    public Long currentId() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        // 调度账户来自已领取的数据库记录，不能从 HTTP 参数或自定义请求头指定。
        if (auth instanceof TaskAuthentication task && task.isAuthenticated()) return task.getPrincipal();
        if (!(auth instanceof JwtAuthenticationToken token) || !token.isAuthenticated()) {
            throw new AccessDeniedException("Authenticated account required");
        }
        var jwt = token.getToken();
        String issuer = jwt.getClaimAsString("iss");
        String subject = jwt.getSubject();
        var account = accounts.findByIssuerAndOidcSubject(issuer, subject);
        if (account.isPresent()) return account.get().getId();

        try {
            return registration.execute(status -> {
                var created = new AccountEntity();
                created.setIssuer(issuer);
                created.setOidcSubject(subject);
                return accounts.saveAndFlush(created).getId();
            });
        } catch (DataIntegrityViolationException race) {
            // 另一请求先创建了同一身份时复用其账户，其他约束错误继续上抛。
            return accounts.findByIssuerAndOidcSubject(issuer, subject).orElseThrow(() -> race).getId();
        }
    }
}
