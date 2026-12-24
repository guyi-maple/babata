package cc.guyimaple.project.babata.security.service.impl;

import cc.guyimaple.project.babata.security.auth.TaskAuthentication;
import cc.guyimaple.project.babata.security.domain.entity.AccountEntity;
import cc.guyimaple.project.babata.security.domain.repository.AccountRepository;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import lombok.RequiredArgsConstructor;

/** 将通过验证的令牌身份映射为唯一的本地账户。 */
@RequiredArgsConstructor
public class OwnerContextImpl implements OwnerContext {
    private final AccountRepository accounts;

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

        var created = new AccountEntity();
        created.setIssuer(issuer);
        created.setOidcSubject(subject);
        try {
            return accounts.register(created).getId();
        } catch (DataIntegrityViolationException race) {
            // 同一页面会并行请求多个接口，首次登录时复用先提交的账户。
            return accounts.findByIssuerAndOidcSubject(issuer, subject).orElseThrow(() -> race).getId();
        }
    }
}
