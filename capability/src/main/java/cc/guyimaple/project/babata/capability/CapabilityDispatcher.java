package cc.guyimaple.project.babata.capability;

import cc.guyimaple.project.babata.security.OwnerContext;
import cc.guyimaple.project.babata.security.PolicyEngine;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;

/** Synchronous, local read-only providers only. Never call external services in this transaction. */
public class CapabilityDispatcher {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SCOPE = "mock.weather.read";
    private static final String ACTIVE = """
            FROM capability c JOIN permission_grant g ON c.id=g.resource_id AND c.owner_id=g.owner_id
            WHERE c.owner_id=? AND c.code=? AND c.version_no=? AND g.scope=?
            AND g.origin='local' AND g.data_scope='public' AND g.approval_mode='READ_ONLY'
            AND g.revoked_at IS NULL AND g.expires_at>clock_timestamp()
            """;
    private final JdbcTemplate jdbc;
    private final OwnerContext owners;
    private final PolicyEngine policy;
    private final CapabilityProvider provider;
    private final CapabilityDescriptor descriptor;
    private final Schema inputSchema;
    private final Schema outputSchema;

    public CapabilityDispatcher(JdbcTemplate jdbc, OwnerContext owners, PolicyEngine policy) {
        this.jdbc = jdbc;
        this.owners = owners;
        this.policy = policy;
        this.provider = new MockWeatherProvider();
        this.descriptor = provider.descriptor();
        var registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
        this.inputSchema = registry.getSchema(descriptor.inputSchema());
        this.outputSchema = registry.getSchema(descriptor.outputSchema());
    }

    public List<GrantedCapability> catalog() {
        return jdbc.query("SELECT c.id, g.id " + ACTIVE + " AND g.used_calls<g.max_calls ORDER BY c.code",
                (rs, n) -> new GrantedCapability(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), descriptor),
                owners.currentId(), descriptor.code(), descriptor.version(), SCOPE);
    }

    /** This opt-in can only authorize the built-in, synthetic weather dataset. */
    @Transactional
    public GrantedCapability enableMockWeather() {
        var owner = owners.currentId();
        UUID id = jdbc.queryForObject("""
                INSERT INTO capability(owner_id, code, version_no) VALUES (?, ?, ?)
                ON CONFLICT(owner_id, code, version_no) DO UPDATE SET updated_at=now() RETURNING id
                """, UUID.class, owner, descriptor.code(), descriptor.version());
        var existing = catalog();
        if (!existing.isEmpty()) return existing.getFirst();
        UUID grant = jdbc.queryForObject("""
                INSERT INTO permission_grant(owner_id, scope, resource_id, origin, data_scope, expires_at,
                                             max_calls, approval_mode)
                VALUES (?, ?, ?, 'local', 'public', now()+interval '1 hour', 20, 'READ_ONLY') RETURNING id
                """, UUID.class, owner, SCOPE, id);
        return new GrantedCapability(id, grant, descriptor);
    }

    @Transactional
    public InvocationResult invoke(UUID capabilityId, UUID grantId, String key, JsonNode input) {
        if (key == null || key.isBlank() || key.length() > 128 || input == null || !inputSchema.validate(input).isEmpty()) {
            throw new IllegalArgumentException("Invalid invocation");
        }
        var owner = owners.currentId();
        var grants = jdbc.queryForList("SELECT g.id " + ACTIVE + " AND c.id=? AND g.id=? FOR UPDATE OF g",
                UUID.class, owner, descriptor.code(), descriptor.version(), SCOPE, capabilityId, grantId);
        if (grants.isEmpty()) throw new AccessDeniedException("Permission denied");
        var ids = jdbc.queryForList("""
                INSERT INTO capability_invocation(owner_id, capability_id, grant_id, idempotency_key, input)
                VALUES (?, ?, ?, ?, ?::jsonb) ON CONFLICT(owner_id, idempotency_key) DO NOTHING RETURNING id
                """, UUID.class, owner, capabilityId, grantId, key, input.toString());
        if (ids.isEmpty()) {
            return jdbc.query("""
                    SELECT id, output FROM capability_invocation
                    WHERE owner_id=? AND idempotency_key=? AND capability_id=? AND grant_id=? AND input=?::jsonb
                    """, (rs, n) -> new InvocationResult(rs.getObject(1, UUID.class), JSON.readTree(rs.getString(2))),
                    owner, key, capabilityId, grantId, input.toString()).stream().findFirst()
                    .orElseThrow(IdempotencyConflict::new);
        }
        policy.reserveRead(grantId, SCOPE, capabilityId, "local", "public");
        var output = provider.invoke(input);
        if (!outputSchema.validate(output).isEmpty()) throw new IllegalStateException("Invalid provider response");
        jdbc.update("UPDATE capability_invocation SET output=?::jsonb, updated_at=now() WHERE owner_id=? AND id=?",
                output.toString(), owner, ids.getFirst());
        return new InvocationResult(ids.getFirst(), output);
    }
}
