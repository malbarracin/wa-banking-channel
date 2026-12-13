package com.bcra.events.messaging.dto;

import java.time.Instant;
import java.util.Objects;

/** Fila inmutable de auditoría de un intento de reproceso. No incluye payload ni secretos. */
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
