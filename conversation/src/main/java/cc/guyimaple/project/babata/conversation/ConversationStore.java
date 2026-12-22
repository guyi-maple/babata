package cc.guyimaple.project.babata.conversation;

import cc.guyimaple.project.babata.domain.ChatTurn;
import cc.guyimaple.project.babata.domain.RunEvent;
import cc.guyimaple.project.babata.domain.TokenUsage;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

final class ConversationStore {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    ConversationStore(JdbcTemplate jdbc, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    private static Conversation read(ResultSet rs, int row) throws SQLException {
        return new Conversation(rs.getObject("id", UUID.class), rs.getObject("agent_id", UUID.class),
                rs.getObject("agent_version_id", UUID.class), rs.getString("title"),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant());
    }

    Conversation create(UUID owner, CreateConversation input) {
        return jdbc.query("""
                INSERT INTO conversation(owner_id, agent_id, agent_version_id, title)
                SELECT a.owner_id, a.id, v.id, COALESCE(?, a.name)
                FROM agent_definition a JOIN agent_version v ON v.owner_id=a.owner_id AND v.agent_id=a.id
                   AND v.id=COALESCE(?, a.current_version_id)
                WHERE a.owner_id=? AND a.id=? RETURNING *
                """, ConversationStore::read, input.title(), input.agentVersionId(), owner, input.agentId())
                .stream().findFirst().orElseThrow();
    }

    Conversation get(UUID owner, UUID id) {
        return jdbc.query("SELECT * FROM conversation WHERE owner_id=? AND id=?", ConversationStore::read, owner, id)
                .stream().findFirst().orElseThrow();
    }

    List<Conversation> list(UUID owner, int limit, int offset) {
        return jdbc.query("""
                SELECT * FROM conversation WHERE owner_id=? ORDER BY updated_at DESC, id LIMIT ? OFFSET ?
                """, ConversationStore::read, owner, limit, offset);
    }

    private static TokenUsage usage(ResultSet rs) throws SQLException {
        if (rs.getObject("total_tokens") == null) return null;
        return new TokenUsage(rs.getObject("prompt_tokens", Integer.class),
                rs.getObject("completion_tokens", Integer.class), rs.getObject("total_tokens", Integer.class));
    }

    List<ConversationMessage> messages(UUID owner, UUID id, int limit, int offset) {
        get(owner, id);
        return jdbc.query("""
                SELECT m.*, t.status, t.prompt_tokens, t.completion_tokens, t.total_tokens
                FROM message m JOIN conversation_turn t USING(owner_id, conversation_id, run_id)
                WHERE m.owner_id=? AND m.conversation_id=? ORDER BY m.sequence LIMIT ? OFFSET ?
                """, (rs, n) -> new ConversationMessage(rs.getObject("id", UUID.class), rs.getObject("run_id", UUID.class),
                rs.getLong("sequence"), rs.getString("role"), rs.getString("body"), rs.getString("status"),
                "ASSISTANT".equals(rs.getString("role")) ? usage(rs) : null, rs.getTimestamp("created_at").toInstant()),
                owner, id, limit, offset);
    }

    ConversationUsage totals(UUID owner, UUID id) {
        get(owner, id);
        return jdbc.queryForObject("""
                SELECT count(*), sum(prompt_tokens), sum(completion_tokens), sum(total_tokens)
                FROM conversation_turn WHERE owner_id=? AND conversation_id=? AND status='COMPLETED'
                """, (rs, n) -> new ConversationUsage(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getLong(4)),
                owner, id);
    }

    List<ChatTurn> history(UUID owner, UUID id) {
        var turns = jdbc.query("""
                SELECT u.body, a.body FROM conversation_turn t
                JOIN message u USING(owner_id, conversation_id, run_id)
                JOIN message a USING(owner_id, conversation_id, run_id)
                WHERE t.owner_id=? AND t.conversation_id=? AND t.status='COMPLETED'
                  AND u.role='USER' AND a.role='ASSISTANT' ORDER BY t.turn_no DESC LIMIT 10
                """, (rs, n) -> new ChatTurn(rs.getString(1), rs.getString(2)), owner, id);
        var selected = new ArrayList<ChatTurn>();
        int remaining = 32000;
        for (var turn : turns) {
            remaining -= turn.user().length() + turn.assistant().length();
            if (remaining < 0) break;
            selected.addFirst(turn);
        }
        return selected;
    }

    TurnReservation reserve(UUID owner, UUID id, String key, String text) {
        return tx.execute(status -> {
            long number = jdbc.queryForList("""
                    SELECT version+1 FROM conversation WHERE owner_id=? AND id=? FOR UPDATE
                    """, Long.class, owner, id).stream().findFirst().orElseThrow();
            // The runtime deadline is 120 seconds. Reclaim an orphan left by a process exit.
            jdbc.update("""
                    UPDATE conversation_turn SET status='FAILED', error_code='INTERRUPTED', updated_at=now()
                    WHERE owner_id=? AND conversation_id=? AND status='RUNNING'
                      AND created_at < clock_timestamp() - interval '150 seconds'
                    """, owner, id);
            var existing = jdbc.query("""
                    SELECT t.*, u.body AS input, a.body AS output FROM conversation_turn t
                    JOIN message u ON u.run_id=t.run_id AND u.owner_id=t.owner_id AND u.role='USER'
                    LEFT JOIN message a ON a.run_id=t.run_id AND a.owner_id=t.owner_id AND a.role='ASSISTANT'
                    WHERE t.owner_id=? AND t.conversation_id=? AND t.idempotency_key=?
                    """, (rs, n) -> {
                if (!text.equals(rs.getString("input"))) throw new ConversationConflict();
                UUID run = rs.getObject("run_id", UUID.class);
                String type = switch (rs.getString("status")) {
                    case "COMPLETED" -> "run.completed";
                    case "FAILED" -> "run.failed";
                    case "CANCELLED" -> "run.cancelled";
                    default -> throw new ConversationConflict();
                };
                String payload = "run.completed".equals(type) ? rs.getString("output") : rs.getString("error_code");
                return new TurnReservation(run, rs.getLong("turn_no"),
                        new RunEvent(run, rs.getLong("terminal_sequence"), type, payload, usage(rs)));
            }, owner, id, key);
            if (!existing.isEmpty()) return existing.getFirst();
            UUID run = UUID.randomUUID();
            int inserted = jdbc.update("""
                    INSERT INTO conversation_turn(owner_id, conversation_id, run_id, turn_no, idempotency_key, status)
                    VALUES (?, ?, ?, ?, ?, 'RUNNING') ON CONFLICT DO NOTHING
                    """, owner, id, run, number, key);
            if (inserted == 0) throw new ConversationConflict();
            jdbc.update("UPDATE conversation SET version=?, updated_at=now() WHERE owner_id=? AND id=?", number, owner, id);
            insertMessage(owner, id, run, number * 2 - 1, "USER", text);
            return new TurnReservation(run, number, null);
        });
    }

    private void insertMessage(UUID owner, UUID id, UUID run, long sequence, String role, String body) {
        jdbc.update("""
                INSERT INTO message(owner_id, conversation_id, run_id, sequence, role, body) VALUES (?,?,?,?,?,?)
                """, owner, id, run, sequence, role, body);
    }

    boolean finish(UUID owner, UUID id, TurnReservation turn, RunEvent event) {
        String state = switch (event.type()) {
            case "run.completed" -> "COMPLETED";
            case "run.cancelled" -> "CANCELLED";
            case "run.failed" -> "FAILED";
            default -> throw new IllegalArgumentException("Not a terminal event");
        };
        boolean success = "COMPLETED".equals(state);
        TokenUsage usage = event.usage();
        return Boolean.TRUE.equals(tx.execute(status -> {
            int changed = jdbc.update("""
                    UPDATE conversation_turn SET status=?, error_code=?, terminal_sequence=?, prompt_tokens=?,
                        completion_tokens=?, total_tokens=?, updated_at=now()
                    WHERE owner_id=? AND conversation_id=? AND run_id=? AND status='RUNNING'
                    """, state, success ? null : event.payload(), event.sequence(),
                    usage == null ? null : usage.promptTokens(), usage == null ? null : usage.completionTokens(),
                    usage == null ? null : usage.totalTokens(), owner, id, turn.runId());
            if (changed == 0) return false;
            if (success) insertMessage(owner, id, turn.runId(), turn.number() * 2, "ASSISTANT", event.payload());
            return true;
        }));
    }
}
