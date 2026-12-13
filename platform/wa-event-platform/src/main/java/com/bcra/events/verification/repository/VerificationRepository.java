package com.bcra.events.verification.repository;

import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Stores the verification effect and its deduplication key in one durable row. */
public class VerificationRepository {
    private final JdbcTemplate jdbc;

    public VerificationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Applies the verification effect once per consumer group and event. */
    public void apply(String group, String eventId, String conversationId) {
        try {
            jdbc.update("INSERT INTO verification_effect (consumer_group, event_id, conversation_id) VALUES (?, ?, ?)",
                    group, eventId, conversationId);
        } catch (DuplicateKeyException duplicate) {
            // The unique key makes a redelivery a no-op.
        }
    }

    /** Returns identifiers in insertion order. */
    public List<String> events(String group) {
        return jdbc.queryForList("SELECT event_id FROM verification_effect WHERE consumer_group = ? ORDER BY sequence_id",
                String.class, group);
    }
}
