package com.bcra.events.messaging.service;

import com.bcra.events.contract.service.EventSchemaValidator;
import com.fasterxml.jackson.databind.JsonNode;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Service;

/** Publica eventos operativos ya validados y expone el resultado de entrega de Kafka. */
@Service
public class EventProducerService {
    private static final Logger LOGGER = LoggerFactory.getLogger(EventProducerService.class);
    private static final Map<String, String> TOPICS = Map.of(
            "MessageReceived:1", "wa.message.received.v1",
            "MessageReadyToSend:1", "wa.message.ready-to-send.v1",
            "MessageStatus:1", "wa.message.status.v1");
    private final EventSchemaValidator validator;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final MeterRegistry metrics;

    public EventProducerService(EventSchemaValidator validator, KafkaTemplate<String, String> kafkaTemplate,
            MeterRegistry metrics) {
        this.validator = validator;
        this.kafkaTemplate = kafkaTemplate;
        this.metrics = metrics;
    }

    /** Valida el evento y lo publica con clave {@code conversationId} y headers alineados al sobre. */
    public CompletableFuture<SendResult<String, String>> publish(JsonNode event) {
        validator.validate(event);
        String type = event.path("eventType").asText();
        String version = event.path("eventVersion").asText();
        ProducerRecord<String, String> record = new ProducerRecord<>(TOPICS.get(type + ":" + version),
                event.path("conversationId").asText(), event.toString());
        for (String header : new String[] {"correlationId", "eventType", "eventVersion"}) {
            record.headers().add(header, event.path(header).asText().getBytes(StandardCharsets.UTF_8));
        }
        String correlationId = event.path("correlationId").asText();
        try {
            return kafkaTemplate.send(record).whenComplete((result, error) -> {
                try (MDC.MDCCloseable ignored = MDC.putCloseable("correlationId", correlationId)) {
                    if (error == null) {
                        metrics.counter("events.publish", "result", "success").increment();
                        LOGGER.info("Event published");
                    } else {
                        metrics.counter("events.publish", "result", "error").increment();
                        LOGGER.warn("Event publication failed");
                    }
                }
            });
        } catch (RuntimeException exception) {
            metrics.counter("events.publish", "result", "error").increment();
            try (MDC.MDCCloseable ignored = MDC.putCloseable("correlationId", correlationId)) {
                LOGGER.warn("Event publication failed");
            }
            throw exception;
        }
    }
}
