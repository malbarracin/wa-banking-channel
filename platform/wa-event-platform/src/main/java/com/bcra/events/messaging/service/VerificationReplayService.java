package com.bcra.events.messaging.service;

import com.bcra.events.messaging.dto.ReplayCommand;
import com.bcra.events.messaging.dto.ReplayAuditEntry;
import com.bcra.events.messaging.repository.ReplayAuditRepository;
import com.bcra.events.verification.repository.VerificationRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.springframework.kafka.core.ConsumerFactory;

/** Reprocesa una entrada concreta de DLQ aplicando el efecto durable del consumidor de verificación. */
public class VerificationReplayService {
    private static final String DLQ = "wa.message.dlq.v1";
    private final ConsumerFactory<String, String> consumers;
    private final ObjectMapper mapper;
    private final OidcSupportIdentity identity;
    private final ReplayService replay;
    private final VerificationRepository repository;
    private final ReplayAuditRepository audit;
    private final String group;

    public VerificationReplayService(ConsumerFactory<String, String> consumers, ObjectMapper mapper,
            OidcSupportIdentity identity, ReplayService replay, VerificationRepository repository,
            ReplayAuditRepository audit, String group) {
        this.consumers = consumers;
        this.mapper = mapper;
        this.identity = identity;
        this.replay = replay;
        this.repository = repository;
        this.audit = audit;
        this.group = group;
    }

    /** Autoriza a soporte, lee un registro de DLQ y aplica el efecto idempotente del consumidor de verificación. */
    public void replay(String token, int partition, long offset, String diagnosis) {
        var actor = identity.authenticate(token);
        if (partition < 0 || offset < 0 || diagnosis == null || diagnosis.isBlank()) {
            throw new IllegalArgumentException("Invalid replay coordinates or diagnosis");
        }
        audit.append(new ReplayAuditEntry(Instant.now(), actor.subject(), DLQ, partition, offset,
                null, null, null, diagnosis, "LOOKUP"));
        TopicPartition location = new TopicPartition(DLQ, partition);
        try (Consumer<String, String> consumer = consumers.createConsumer()) {
            consumer.assign(List.of(location));
            consumer.seek(location, offset);
            for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofSeconds(5))) {
                if (record.offset() == offset) {
                    JsonNode deadLetter = mapper.readTree(record.value());
                    if (!group.equals(deadLetter.path("consumerGroup").asText())) {
                        throw new IllegalArgumentException("DLQ record belongs to another consumer group");
                    }
                    replay.replay(new ReplayCommand(token, deadLetter, diagnosis), event -> repository.apply(group,
                            event.path("eventId").asText(), event.path("conversationId").asText()));
                    return;
                }
            }
            throw new IllegalArgumentException("DLQ record not found");
        } catch (java.io.IOException exception) {
            throw new IllegalArgumentException("Invalid DLQ record", exception);
        }
    }
}
