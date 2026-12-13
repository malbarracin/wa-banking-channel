package com.bcra.events.verification.service;

import com.bcra.events.contract.service.EventSchemaValidator;
import com.bcra.events.verification.repository.VerificationRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;

/** Synchronous verification consumer: return only after its local effect is durable. */
public class VerificationConsumer {
    private final String group;
    private final ObjectMapper mapper;
    private final EventSchemaValidator validator;
    private final VerificationRepository repository;

    public VerificationConsumer(String group, ObjectMapper mapper, EventSchemaValidator validator,
            VerificationRepository repository) {
        this.group = group;
        this.mapper = mapper;
        this.validator = validator;
        this.repository = repository;
    }

    /** Validates the contract and Kafka metadata before applying the effect. */
    public void consume(ConsumerRecord<String, String> record) throws JsonProcessingException {
        JsonNode event = mapper.readTree(record.value());
        validator.validate(event);
        if (!event.path("conversationId").asText().equals(record.key())) {
            throw new IllegalArgumentException("Conversation key does not match event");
        }
        for (String name : new String[] {"correlationId", "eventType", "eventVersion"}) {
            Header header = record.headers().lastHeader(name);
            if (header == null || !event.path(name).asText().equals(new String(header.value(), StandardCharsets.UTF_8))) {
                throw new IllegalArgumentException("Event header does not match event: " + name);
            }
        }
        repository.apply(group, event.path("eventId").asText(), record.key());
    }
}
