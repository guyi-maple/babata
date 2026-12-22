package cc.guyimaple.project.babata.model;

import cc.guyimaple.project.babata.domain.SecretRef;
import cc.guyimaple.project.babata.domain.SecretResolver;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.jdbc.core.DataClassRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

public final class ModelService {
    private final JdbcTemplate jdbc;
    private final Supplier<UUID> owner;
    private final SecretResolver secrets;
    private final Set<String> allowed;
    private static final DataClassRowMapper<Provider> PROVIDER = new DataClassRowMapper<>(Provider.class);
    private static final DataClassRowMapper<ModelProfile> PROFILE = new DataClassRowMapper<>(ModelProfile.class);

    public ModelService(JdbcTemplate jdbc, Supplier<UUID> owner, SecretResolver secrets, Set<String> allowed) {
        this.jdbc = jdbc;
        this.owner = owner;
        this.secrets = secrets;
        this.allowed = Set.copyOf(allowed);
    }

    private static String text(String value, int limit) {
        if (value == null || value.isBlank() || value.length() > limit || value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid model configuration");
        }
        return value.strip();
    }

    private String checkedUrl(String url) {
        if (url == null || !allowed.contains(url)) throw new IllegalArgumentException("Endpoint not allowed");
        URI uri = URI.create(url);
        if (uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || !("https".equals(uri.getScheme()) || ("http".equals(uri.getScheme())
                && Set.of("localhost", "127.0.0.1", "[::1]").contains(uri.getHost())))) {
            throw new IllegalArgumentException("Invalid model endpoint");
        }
        return url;
    }

    public Provider create(ProviderInput input) {
        var ref = new SecretRef(input.secretRef());
        return jdbc.queryForObject("""
                INSERT INTO model_provider(owner_id, name, base_url, secret_ref)
                VALUES (?, ?, ?, ?) RETURNING id, name, base_url, enabled
                """, PROVIDER, owner.get(), text(input.name(), 80), checkedUrl(input.baseUrl()), ref.alias());
    }

    public List<Provider> providers(int limit, int offset) {
        return jdbc.query("""
                SELECT id, name, base_url, enabled FROM model_provider
                WHERE owner_id=? ORDER BY created_at, id LIMIT ? OFFSET ?
                """, PROVIDER, owner.get(), limit, offset);
    }

    public ModelProfile create(ProfileInput input) {
        var temperature = input.temperature();
        var maxTokens = input.maxTokens();
        int timeout = input.timeoutSeconds() == null ? 30 : input.timeoutSeconds();
        if (input.providerId() == null || timeout < 1 || timeout > 300 || (maxTokens != null && maxTokens < 1)
                || (temperature != null && (!Double.isFinite(temperature) || temperature < 0 || temperature > 2))) {
            throw new IllegalArgumentException("Invalid model options");
        }
        return jdbc.query("""
                INSERT INTO model_profile(owner_id, provider_id, name, model_name, temperature, max_tokens, timeout_seconds)
                SELECT owner_id, id, ?, ?, ?, ?, ? FROM model_provider WHERE owner_id=? AND id=? AND enabled
                RETURNING id, provider_id, name, model_name, temperature, max_tokens, timeout_seconds, enabled
                """, PROFILE, text(input.name(), 80), text(input.modelName(), 200), temperature, maxTokens,
                timeout, owner.get(), input.providerId()).stream().findFirst().orElseThrow();
    }

    public List<ModelProfile> profiles(int limit, int offset) {
        return jdbc.query("""
                SELECT id, provider_id, name, model_name, temperature, max_tokens, timeout_seconds, enabled
                FROM model_profile WHERE owner_id=? ORDER BY created_at, id LIMIT ? OFFSET ?
                """, PROFILE, owner.get(), limit, offset);
    }

    public ChatModel byId(UUID id) {
        return resolve("m.id", id);
    }

    public boolean available(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM model_profile m JOIN model_provider p
                ON m.provider_id=p.id AND m.owner_id=p.owner_id
                WHERE m.owner_id=? AND m.id=? AND m.enabled AND p.enabled)
                """, Boolean.class, owner.get(), id));
    }

    public ChatModel byName(String name) {
        return resolve("m.name", name);
    }

    public boolean test(UUID id) {
        try {
            var reply = resolve("m.id", id).call("Reply with OK");
            return reply != null && !reply.isBlank();
        } catch (NoSuchElementException missing) {
            throw missing;
        } catch (RuntimeException failure) {
            // Provider errors may contain request headers or response bodies.
            return false;
        }
    }

    private ChatModel resolve(String column, Object key) {
        var rows = jdbc.query("""
                SELECT m.id, m.provider_id, m.name, m.model_name, m.temperature, m.max_tokens,
                       m.timeout_seconds, m.enabled, p.base_url, p.secret_ref
                FROM model_profile m JOIN model_provider p ON m.provider_id=p.id AND m.owner_id=p.owner_id
                WHERE m.enabled AND p.enabled AND m.owner_id=? AND
                """ + column + "=?", (rs, n) -> new ModelConnection(PROFILE.mapRow(rs, n),
                        rs.getString("base_url"), new SecretRef(rs.getString("secret_ref"))), owner.get(), key);
        var config = rows.stream().findFirst().orElseThrow();
        var profile = config.profile();
        var options = OpenAiChatOptions.builder().baseUrl(checkedUrl(config.baseUrl()))
                .apiKey(secrets.resolve(config.secret())).model(profile.modelName())
                .timeout(Duration.ofSeconds(profile.timeoutSeconds()));
        if (profile.temperature() != null) options.temperature(profile.temperature());
        if (profile.maxTokens() != null) options.maxTokens(profile.maxTokens());
        return OpenAiChatModel.builder().options(options.build()).build();
    }
}
