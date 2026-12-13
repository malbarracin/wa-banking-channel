package com.bcra.events.messaging.dto;

import java.time.Instant;
import java.util.Objects;

/** Immutable audit row for a support replay attempt. Does not carry payloads or secrets. */
public record ReplayAuditEntry(
        Instant recordedAt,
        String actorSubject,
        String sourceTopic,
        int sourcePartition,
        long sourceOffset,
        String eventId,
        String conversationId,
        String correlationId,
        String diagnosisReference,
        String result) {
    public ReplayAuditEntry {
        Objects.requireNonNull(recordedAt, "recordedAt");
        Objects.requireNonNull(actorSubject, "actorSubject");
        Objects.requireNonNull(sourceTopic, "sourceTopic");
        Objects.requireNonNull(diagnosisReference, "diagnosisReference");
        Objects.requireNonNull(result, "result");
    }
}
