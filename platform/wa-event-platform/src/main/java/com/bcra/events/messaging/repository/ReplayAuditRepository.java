package com.bcra.events.messaging.repository;

import com.bcra.events.messaging.dto.ReplayAuditEntry;

/** Append-only durable audit for authorized replay attempts. */
@FunctionalInterface
public interface ReplayAuditRepository {
    /** Persists one immutable audit row. Failure must abort the replay before any effect. */
    void append(ReplayAuditEntry entry);
}
