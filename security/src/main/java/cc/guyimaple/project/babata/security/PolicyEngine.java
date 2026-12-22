package cc.guyimaple.project.babata.security;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import java.util.UUID;

public final class PolicyEngine {
    private final JdbcTemplate jdbc;
    private final OwnerContext owners;

    PolicyEngine(JdbcTemplate jdbc, OwnerContext owners) {
        this.jdbc = jdbc;
        this.owners = owners;
    }

    /** Only for server-classified, read-only operations. Reserve before dispatch. */
    public void reserveRead(UUID grantId, String scope, UUID resourceId, String origin, String dataScope) {
        int count = jdbc.update("""
                UPDATE permission_grant SET used_calls=used_calls+1, version=version+1, updated_at=clock_timestamp()
                WHERE id=? AND owner_id=? AND scope=? AND resource_id=? AND origin=? AND data_scope=?
                  AND revoked_at IS NULL AND expires_at>clock_timestamp() AND used_calls<max_calls
                  AND approval_mode='READ_ONLY'
                """, grantId, owners.currentId(), scope, resourceId, origin, dataScope);
        if (count != 1) throw new AccessDeniedException("Permission denied");
    }
}
