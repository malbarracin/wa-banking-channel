package com.bcra.events.messaging.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bcra.events.contract.service.EventSchemaValidator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;

class EventProducerServiceTest {
    private final ObjectMapper mapper = new ObjectMapper();
    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final EventProducerService producer = new EventProducerService(new EventSchemaValidator(mapper), kafka,
            metrics);

    @Test
    @DisplayName("Publishes a valid event with matching key and headers")
    void publishesValidEvent() throws Exception {
        JsonNode event = example("valid");
        when(kafka.send(any(ProducerRecord.class))).thenReturn(new CompletableFuture<>());
        producer.publish(event);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<ProducerRecord<String, String>> captor = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafka).send(captor.capture());
        ProducerRecord<String, String> record = captor.getValue();
        assertThat(record.topic()).isEqualTo("wa.message.received.v1");
        assertThat(record.key()).isEqualTo(event.path("conversationId").asText());
        for (String header : new String[] {"correlationId", "eventType", "eventVersion"}) {
            assertThat(new String(record.headers().lastHeader(header).value(), StandardCharsets.UTF_8))
                    .isEqualTo(event.path(header).asText());
        }
    }

    @Test
    @DisplayName("Counts acknowledged and failed publications")
    void countsPublicationResults() throws Exception {
        CompletableFuture<org.springframework.kafka.support.SendResult<String, String>> success = new CompletableFuture<>();
        CompletableFuture<org.springframework.kafka.support.SendResult<String, String>> failure = new CompletableFuture<>();
        when(kafka.send(any(ProducerRecord.class))).thenReturn(success, failure);
        producer.publish(example("valid"));
        producer.publish(example("valid"));
        success.complete(null);
        failure.completeExceptionally(new IllegalStateException("sensitive details"));
        assertThat(metrics.get("events.publish").tag("result", "success").counter().count()).isEqualTo(1);
        assertThat(metrics.get("events.publish").tag("result", "error").counter().count()).isEqualTo(1);
        assertThat(org.slf4j.MDC.get("correlationId")).isNull();
    }

    @Test
    @DisplayName("Counts synchronous publication failures and clears correlation")
    void countsSynchronousFailure() throws Exception {
        when(kafka.send(any(ProducerRecord.class))).thenThrow(new IllegalStateException("failure"));
        JsonNode event = example("valid");
        assertThatThrownBy(() -> producer.publish(event)).isInstanceOf(IllegalStateException.class);
        assertThat(metrics.get("events.publish").tag("result", "error").counter().count()).isEqualTo(1);
        assertThat(org.slf4j.MDC.get("correlationId")).isNull();
    }

    @Test
    @DisplayName("Rejects an invalid event before sending to Kafka")
    void rejectsInvalidEvent() throws Exception {
        JsonNode event = example("invalid");
        assertThatThrownBy(() -> producer.publish(event)).isInstanceOf(IllegalArgumentException.class);
        verify(kafka, never()).send(any(ProducerRecord.class));
    }

    @Test
    @DisplayName("Rejects malformed identifiers and timestamps before sending")
    void rejectsInvalidEnvelopeFormats() throws Exception {
        ObjectNode event = (ObjectNode) example("valid");
        event.put("eventId", "not-a-uuid");
        assertThatThrownBy(() -> producer.publish(event)).isInstanceOf(IllegalArgumentException.class);
        event.put("eventId", "123e4567-e89b-42d3-a456-426614174000");
        event.put("occurredAt", "not-a-dateZ");
        assertThatThrownBy(() -> producer.publish(event)).isInstanceOf(IllegalArgumentException.class);
        verify(kafka, never()).send(any(ProducerRecord.class));
    }

    private JsonNode example(String validity) throws Exception {
        return mapper.readTree(Files.readString(Path.of("../../shared/contracts/events/examples",
                "wa.message.received.v1." + validity + ".json")));
    }
}
