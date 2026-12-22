package cc.guyimaple.project.babata.security;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

public final class OwnerContext {
    private final JdbcTemplate jdbc;

    OwnerContext(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public UUID currentId() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (!(auth instanceof JwtAuthenticationToken token) || !token.isAuthenticated()) {
            throw new AccessDeniedException("Authenticated account required");
        }
        var jwt = token.getToken();
        String issuer = jwt.getClaimAsString("iss");
        String subject = jwt.getSubject();
        var ids = jdbc.queryForList("SELECT id FROM account WHERE issuer=? AND oidc_subject=?",
                UUID.class, issuer, subject);
        if (!ids.isEmpty()) return ids.getFirst();
        return jdbc.queryForObject("""
                INSERT INTO account(issuer, oidc_subject) VALUES (?, ?)
                ON CONFLICT (issuer, oidc_subject) DO UPDATE SET issuer=excluded.issuer RETURNING id
                """, UUID.class, issuer, subject);
    }
}
