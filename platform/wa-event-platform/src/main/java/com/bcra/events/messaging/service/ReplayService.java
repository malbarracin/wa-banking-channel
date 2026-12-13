package com.bcra.events.messaging.service;

import com.bcra.events.contract.service.EventSchemaValidator;
import com.bcra.events.messaging.dto.AuthenticatedSupportActor;
import com.bcra.events.messaging.dto.ReplayAuditEntry;
import com.bcra.events.messaging.dto.ReplayCommand;
import com.bcra.events.messaging.repository.ReplayAuditRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reproceso autorizado de DLQ para soporte. Conserva identificadores originales, revalida el contrato y delega
 * el efecto idempotente al llamador. Un reproceso posterior no restaura el orden de efectos de la conversación.
 */
public class ReplayService {
    private static final Logger LOG = LoggerFactory.getLogger(ReplayService.class);

    private final ObjectMapper mapper;
    private final EventSchemaValidator validator;
    private final OidcSupportIdentity identity;
    private final ReplayAuditRepository audit;
    private final Clock clock;
    private final boolean enabled;

    public ReplayService(
            ObjectMapper mapper,
            EventSchemaValidator validator,
            OidcSupportIdentity identity,
            ReplayAuditRepository audit,
            Clock clock,
            boolean enabled) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.validator = Objects.requireNonNull(validator, "validator");
        this.identity = identity;
        this.audit = audit;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.enabled = enabled;
    }

    /** Disabled integration: identity and durable audit are unavailable until configured per environment. */
    public static ReplayService disabled(ObjectMapper mapper, EventSchemaValidator validator) {
        return new ReplayService(mapper, validator, null, null, Clock.systemUTC(), false);
    }

    /**
     * Replays one diagnosed DLQ record after OIDC authorization and an initial durable audit row.
     *
     * @param command bearer token, DLQ body and diagnosis reference
     * @param effect idempotent consumer effect (deduplicates by eventId)
     */
    public void replay(ReplayCommand command, RecordRecoveryService.Effect effect) {
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(effect, "effect");
        if (!enabled || identity == null || audit == null) {
            throw new IllegalStateException("Replay is disabled until OIDC and audit storage are configured");
        }
        AuthenticatedSupportActor actor = identity.authenticate(command.accessToken());
        JsonNode deadLetter = command.deadLetter();
        String sourceTopic = textOrEmpty(deadLetter, "sourceTopic");
        int sourcePartition = deadLetter.path("sourcePartition").asInt(-1);
        long sourceOffset = deadLetter.path("sourceOffset").asLong(-1L);
        String eventId = null;
        String conversationId = null;
        String correlationId = null;
        appendAudit(actor, sourceTopic, sourcePartition, sourceOffset, null, null, null, command.diagnosisReference(),
                "STARTED");
        try {
            byte[] original = Base64.getDecoder().decode(deadLetter.path("originalBase64").asText());
            JsonNode event = mapper.readTree(original);
            validator.validate(event);
            eventId = textOrNull(event, "eventId");
            conversationId = textOrNull(event, "conversationId");
            correlationId = textOrNull(event, "correlationId");
            effect.apply(event);
            appendAudit(actor, sourceTopic, sourcePartition, sourceOffset, eventId, conversationId, correlationId,
                    command.diagnosisReference(), "COMPLETED");
        } catch (IOException | IllegalArgumentException exception) {
            appendAudit(actor, sourceTopic, sourcePartition, sourceOffset, eventId, conversationId, correlationId,
                    command.diagnosisReference(), "INVALID");
            throw new IllegalArgumentException("Replay rejected: invalid or unreprocessable event", exception);
        } catch (RuntimeException exception) {
            appendAudit(actor, sourceTopic, sourcePartition, sourceOffset, eventId, conversationId, correlationId,
                    command.diagnosisReference(), "FAILED");
            throw exception;
        }
    }

    private void appendAudit(
            AuthenticatedSupportActor actor,
            String sourceTopic,
            int sourcePartition,
            long sourceOffset,
            String eventId,
            String conversationId,
            String correlationId,
            String diagnosisReference,
            String result) {
        try {
            audit.append(new ReplayAuditEntry(
                    Instant.now(clock),
                    actor.subject(),
                    sourceTopic,
                    sourcePartition,
                    sourceOffset,
                    eventId,
                    conversationId,
                    correlationId,
                    diagnosisReference,
                    result));
        } catch (RuntimeException exception) {
            LOG.error("Durable replay audit failed; aborting without effect");
            throw new IllegalStateException("Replay audit unavailable", exception);
        }
    }

    private static String textOrEmpty(JsonNode node, String field) {
        String value = node.path(field).asText("");
        return value.isBlank() ? "unknown" : value;
    }

    private static String textOrNull(JsonNode node, String field) {
        String value = node.path(field).asText(null);
        return value == null || value.isBlank() ? null : value;
    }
}
