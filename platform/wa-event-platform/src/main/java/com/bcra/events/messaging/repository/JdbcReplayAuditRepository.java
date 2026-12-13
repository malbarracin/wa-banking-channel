package com.bcra.events.messaging.repository;

import com.bcra.events.messaging.dto.ReplayAuditEntry;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;

/** PostgreSQL-backed append-only audit store for support replay. */
public class JdbcReplayAuditRepository implements ReplayAuditRepository {
    private static final String INSERT = """
            INSERT INTO replay_audit (
                recorded_at, actor_subject, source_topic, source_partition, source_offset,
                event_id, conversation_id, correlation_id, diagnosis_reference, result)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private final JdbcTemplate jdbc;

    public JdbcReplayAuditRepository(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public void append(ReplayAuditEntry entry) {
        Objects.requireNonNull(entry, "entry");
        jdbc.update(
                INSERT,
                entry.recordedAt(),
                entry.actorSubject(),
                entry.sourceTopic(),
                entry.sourcePartition(),
                entry.sourceOffset(),
                entry.eventId(),
                entry.conversationId(),
                entry.correlationId(),
                entry.diagnosisReference(),
                entry.result());
    }
}
