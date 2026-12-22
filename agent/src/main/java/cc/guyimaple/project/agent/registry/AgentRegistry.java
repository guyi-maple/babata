package cc.guyimaple.project.agent.registry;

import cc.guyimaple.project.babata.domain.AgentFactory;
import cc.guyimaple.project.babata.domain.AgentHandle;
import cc.guyimaple.project.babata.domain.AgentKind;
import cc.guyimaple.project.babata.domain.AgentVersionRef;
import cc.guyimaple.project.babata.domain.ResolvedAgentDefinition;
import org.springframework.jdbc.core.DataClassRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;

public class AgentRegistry {
    private static final String DEFINITIONS = """
            SELECT a.id, a.name, a.description, a.kind, a.current_version_id, a.version,
                   EXISTS(SELECT 1 FROM agent_draft d WHERE d.owner_id=a.owner_id AND d.agent_id=a.id) AS has_draft
            FROM agent_definition a WHERE a.owner_id=?
            """;
    private static final String VERSIONS = """
            SELECT id, agent_id, version_no, kind, model_profile_id, instructions, capability_refs, published_at
            FROM agent_version WHERE owner_id=? AND agent_id=?
            """;
    private static final DataClassRowMapper<AgentDefinition> DEFINITION = new DataClassRowMapper<>(AgentDefinition.class);
    private final JdbcTemplate jdbc;
    private final Supplier<UUID> owner;
    private final Predicate<UUID> availableModel;
    private final Supplier<Set<String>> allowedTools;
    private final List<AgentFactory> factories;

    public AgentRegistry(JdbcTemplate jdbc, Supplier<UUID> owner, Predicate<UUID> availableModel,
                         Supplier<Set<String>> allowedTools, List<AgentFactory> factories) {
        this.jdbc = jdbc;
        this.owner = owner;
        this.availableModel = availableModel;
        this.allowedTools = allowedTools;
        this.factories = List.copyOf(factories);
    }

    public List<AgentDefinition> list(int limit, int offset) {
        return jdbc.query(DEFINITIONS + " ORDER BY a.created_at, a.id LIMIT ? OFFSET ?", DEFINITION,
                owner.get(), limit, offset);
    }

    public AgentDefinition get(UUID id) {
        return jdbc.query(DEFINITIONS + " AND a.id=?", DEFINITION, owner.get(), id).stream().findFirst().orElseThrow();
    }

    @Transactional
    public AgentDefinition create(NewAgent input) {
        var kind = input.kind() == null ? AgentKind.CHAT_CLIENT : input.kind();
        if (input.name() == null || input.name().isBlank() || input.name().length() > 100
                || (input.description() != null && input.description().length() > 2000)) {
            throw new IllegalArgumentException("Invalid agent");
        }
        factory(kind);
        var id = jdbc.queryForObject("""
                INSERT INTO agent_definition(owner_id, name, description, kind) VALUES (?, ?, ?, ?) RETURNING id
                """, UUID.class, owner.get(), input.name().strip(),
                input.description() == null ? "" : input.description(), kind.name());
        return get(id);
    }

    private void lock(UUID account, UUID id, long expected) {
        long actual = jdbc.queryForList("""
                SELECT version FROM agent_definition WHERE owner_id=? AND id=? FOR UPDATE
                """, Long.class, account, id).stream().findFirst().orElseThrow();
        if (actual != expected) throw new AgentConflict();
    }

    private void validate(AgentDraft draft) {
        if (!availableModel.test(draft.modelProfileId())
                || (!draft.capabilityRefs().isEmpty() && !allowedTools.get().containsAll(draft.capabilityRefs()))) {
            throw new NoSuchElementException();
        }
    }

    private static AgentDraft configuration(ResultSet rs) throws SQLException {
        return new AgentDraft(rs.getObject("model_profile_id", UUID.class), rs.getString("instructions"),
                List.of((String[]) rs.getArray("capability_refs").getArray()));
    }

    public AgentDraft draft(UUID id) {
        return jdbc.query("""
                SELECT model_profile_id, instructions, capability_refs FROM agent_draft WHERE owner_id=? AND agent_id=?
                """, (rs, n) -> configuration(rs), owner.get(), id).stream().findFirst().orElseThrow();
    }

    @Transactional
    public AgentDefinition save(UUID id, long expected, AgentDraft draft) {
        UUID account = owner.get();
        lock(account, id, expected);
        validate(draft);
        jdbc.update("""
                INSERT INTO agent_draft(owner_id, agent_id, model_profile_id, instructions, capability_refs)
                VALUES (?, ?, ?, ?, ?::text[])
                ON CONFLICT(agent_id) DO UPDATE SET model_profile_id=excluded.model_profile_id,
                    instructions=excluded.instructions, capability_refs=excluded.capability_refs, updated_at=now()
                """, account, id, draft.modelProfileId(), draft.instructions(), draft.capabilityRefs().toArray(String[]::new));
        jdbc.update("UPDATE agent_definition SET version=version+1, updated_at=now() WHERE owner_id=? AND id=?", account, id);
        return get(id);
    }

    @Transactional
    public PublishedAgent publish(UUID id, long expected) {
        UUID account = owner.get();
        lock(account, id, expected);
        if (!get(id).hasDraft()) throw new AgentConflict();
        validate(draft(id));
        UUID version = jdbc.queryForObject("""
                INSERT INTO agent_version(owner_id, agent_id, version_no, kind, model_profile_id, instructions, capability_refs)
                SELECT d.owner_id, d.agent_id, (SELECT COALESCE(MAX(v.version_no),0)+1 FROM agent_version v
                        WHERE v.owner_id=d.owner_id AND v.agent_id=d.agent_id),
                       a.kind, d.model_profile_id, d.instructions, d.capability_refs
                FROM agent_draft d JOIN agent_definition a ON a.owner_id=d.owner_id AND a.id=d.agent_id
                WHERE d.owner_id=? AND d.agent_id=? RETURNING id
                """, UUID.class, account, id);
        jdbc.update("DELETE FROM agent_draft WHERE owner_id=? AND agent_id=?", account, id);
        pointTo(account, id, version);
        return version(id, version);
    }

    private void pointTo(UUID account, UUID id, UUID version) {
        jdbc.update("""
                UPDATE agent_definition SET current_version_id=?, version=version+1, updated_at=now()
                WHERE owner_id=? AND id=?
                """, version, account, id);
    }

    @Transactional
    public AgentDefinition activate(UUID id, UUID version, long expected) {
        UUID account = owner.get();
        lock(account, id, expected);
        validate(version(id, version).configuration());
        pointTo(account, id, version);
        return get(id);
    }

    private static PublishedAgent readVersion(ResultSet rs, int index) throws SQLException {
        return new PublishedAgent(rs.getObject("id", UUID.class), rs.getObject("agent_id", UUID.class),
                rs.getInt("version_no"), AgentKind.valueOf(rs.getString("kind")), configuration(rs),
                rs.getTimestamp("published_at").toInstant());
    }

    public List<PublishedAgent> versions(UUID id, int limit, int offset) {
        return jdbc.query(VERSIONS + " ORDER BY version_no DESC LIMIT ? OFFSET ?", AgentRegistry::readVersion,
                owner.get(), id, limit, offset);
    }

    public PublishedAgent version(UUID id, UUID version) {
        return jdbc.query(VERSIONS + " AND id=?", AgentRegistry::readVersion, owner.get(), id, version)
                .stream().findFirst().orElseThrow();
    }

    private AgentFactory factory(AgentKind kind) {
        return factories.stream().filter(f -> f.supports(kind)).findFirst().orElseThrow();
    }

    public AgentHandle resolve(AgentVersionRef ref) {
        var definition = definition(ref);
        return factory(definition.kind()).build(definition);
    }

    private ResolvedAgentDefinition definition(AgentVersionRef ref) {
        if (!ref.ownerId().equals(owner.get())) throw new NoSuchElementException();
        var snapshot = version(ref.agentId(), ref.versionId());
        var draft = snapshot.configuration();
        validate(draft);
        return new ResolvedAgentDefinition(ref, snapshot.kind(),
                draft.modelProfileId(), draft.instructions(), draft.capabilityRefs());
    }
}
