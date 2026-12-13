package com.bcra.events.messaging.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bcra.events.config.ObservabilityProperties;
import com.bcra.events.contract.service.EventSchemaValidator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;

class RecordRecoveryServiceTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final EventSchemaValidator validator = new EventSchemaValidator(mapper);
    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final ConsumerLagObserver lagObserver = mock(ConsumerLagObserver.class);
    private final List<Long> delays = new ArrayList<>();
    private final RecordRecoveryService recovery =
            new RecordRecoveryService(mapper, validator, kafka, metrics, lagObserver, delays::add);

    @Test
    @DisplayName("Agota cuatro intentos y confirma DLQ antes de retornar")
    void retriesAndPublishes() throws Exception {
        when(kafka.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.completedFuture(null));
        AtomicInteger calls = new AtomicInteger();
        recovery.process(validRecord(), "group", event -> {
            calls.incrementAndGet();
            throw new IllegalStateException("transient");
        });
        assertThat(calls).hasValue(4);
        assertThat(delays).containsExactly(1000L, 5000L, 30000L);
        JsonNode dlq = sent();
        assertThat(dlq.path("attempts").asInt()).isEqualTo(4);
        assertThat(dlq.path("errorCode").asText()).isEqualTo("PROCESSING_FAILED");
        assertThat(metrics.get("events.retry").counter().count()).isEqualTo(3);
        assertThat(metrics.get("events.dlq").tag("result", "success").counter().count()).isEqualTo(1);
        assertThat(metrics.get("events.consume").tag("result", "error").counter().count()).isEqualTo(1);
        assertThat(org.slf4j.MDC.get("correlationId")).isNull();
    }

    @Test
    @DisplayName("Un fallo transitorio recuperado aplica el efecto sin publicar en DLQ")
    void transientFailureThenSuccessDoesNotPublishToDlq() throws Exception {
        AtomicInteger calls = new AtomicInteger();

        recovery.process(validRecord(), "group", event -> {
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("transient");
            }
        });

        assertThat(calls).hasValue(2);
        assertThat(delays).containsExactly(1000L);
        verify(kafka, never()).send(any(ProducerRecord.class));
    }

    @Test
    @DisplayName("Un JSON que incumple el esquema se envía directamente a DLQ")
    void schemaViolationGoesDirectlyToDlq() throws Exception {
        when(kafka.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.completedFuture(null));
        AtomicInteger calls = new AtomicInteger();

        recovery.process(new ConsumerRecord<>("source", 0, 5, "key", "{}".getBytes(StandardCharsets.UTF_8)),
                "group", event -> calls.incrementAndGet());

        assertThat(calls).hasValue(0);
        assertThat(delays).isEmpty();
        assertThat(sent().path("errorCode").asText()).isEqualTo("INVALID_EVENT");
    }

    @Test
    @DisplayName("Envía bytes inválidos directamente a DLQ")
    void invalidGoesDirectlyToDlq() throws Exception {
        when(kafka.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.completedFuture(null));
        AtomicInteger calls = new AtomicInteger();
        byte[] bytes = {(byte) 0xff, 0x01};
        recovery.process(new ConsumerRecord<>("source", 0, 5, "key", bytes), "group", event -> calls.incrementAndGet());
        assertThat(calls).hasValue(0);
        assertThat(delays).isEmpty();
        JsonNode deadLetter = sent();
        assertThat(Base64.getDecoder().decode(deadLetter.path("originalBase64").asText())).isEqualTo(bytes);
        var schema = (com.fasterxml.jackson.databind.node.ObjectNode) mapper.readTree(Files.readAllBytes(Path.of(
                "../../shared/contracts/events/wa.message.dlq.v1.schema.json")));
        schema.remove("$id");
        assertThat(JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V7).getSchema(schema).validate(deadLetter))
                .isEmpty();
    }

    @Test
    @DisplayName("No retorna para confirmar el offset cuando falla DLQ")
    void failureLeavesOffsetPending() {
        when(kafka.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.failedFuture(
                new IllegalStateException("unavailable")));
        assertThatThrownBy(() -> recovery.process(new ConsumerRecord<>("source", 0, 2, "key", new byte[] {1}),
                "group", event -> { })).isInstanceOf(IllegalStateException.class);
        assertThat(metrics.get("events.dlq").tag("result", "error").counter().count()).isEqualTo(1);
        assertThat(metrics.get("events.alert.dlq_publish_failed").counter().count()).isEqualTo(1);
        assertThat(org.slf4j.MDC.get("correlationId")).isNull();
    }

    @Test
    @DisplayName("Propaga correlationId en MDC durante el consumo y lo limpia al terminar")
    void propagatesCorrelationIdAndClearsMdc() throws Exception {
        AtomicInteger seen = new AtomicInteger();
        recovery.process(validRecord(), "group", event -> {
            assertThat(org.slf4j.MDC.get("correlationId")).isEqualTo(event.path("correlationId").asText());
            seen.incrementAndGet();
        });
        assertThat(seen).hasValue(1);
        assertThat(metrics.get("events.consume").tag("result", "success").counter().count()).isEqualTo(1);
        assertThat(org.slf4j.MDC.get("correlationId")).isNull();
    }

    @Test
    @DisplayName("El fallo de DLQ reposiciona el registro y no confirma su offset")
    void seeksWithoutCommittingOnDlqFailure() {
        when(kafka.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.failedFuture(
                new IllegalStateException("unavailable")));
        @SuppressWarnings("unchecked")
        Consumer<String, byte[]> consumer = mock(Consumer.class);
        ConsumerRecord<String, byte[]> record = new ConsumerRecord<>("source", 0, 2, "key", new byte[] {1});
        assertThatThrownBy(() -> recovery.processAndCommit(consumer, record, "group", event -> { }))
                .isInstanceOf(IllegalStateException.class);
        verify(consumer).seek(new TopicPartition("source", 0), 2);
        verify(consumer, never()).commitSync(anyMap());
    }

    @Test
    @DisplayName("Un registro que supera el límite de DLQ no publica ni confirma el offset")
    void oversizedRecordLeavesOffsetPending() {
        @SuppressWarnings("unchecked")
        Consumer<String, byte[]> consumer = mock(Consumer.class);
        ConsumerRecord<String, byte[]> record = new ConsumerRecord<>("source", 0, 2, "key", new byte[1_048_579]);
        assertThatThrownBy(() -> recovery.processAndCommit(consumer, record, "group", event -> { }))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("contract limit");
        verify(kafka, never()).send(any(ProducerRecord.class));
        verify(consumer).seek(new TopicPartition("source", 0), 2);
        verify(consumer, never()).commitSync(anyMap());
        assertThat(metrics.get("events.dlq").tag("result", "error").counter().count()).isEqualTo(1);
        assertThat(metrics.get("events.alert.dlq_publish_failed").counter().count()).isEqualTo(1);
    }

    @Test
    @DisplayName("Confirma el offset solo tras la confirmación de DLQ")
    void commitsAfterDlqAcknowledgement() {
        CompletableFuture<org.springframework.kafka.support.SendResult<String, String>> ack = new CompletableFuture<>();
        when(kafka.send(any(ProducerRecord.class))).thenReturn(ack);
        @SuppressWarnings("unchecked")
        Consumer<String, byte[]> consumer = mock(Consumer.class);
        ConsumerRecord<String, byte[]> record = new ConsumerRecord<>("source", 0, 2, "key", new byte[] {1});
        ack.complete(null);
        recovery.processAndCommit(consumer, record, "group", event -> { });
        verify(lagObserver).observe(consumer, "group");
        verify(consumer).commitSync(java.util.Map.of(new TopicPartition("source", 0), new OffsetAndMetadata(3)));
    }

    @Test
    @DisplayName("processAndCommit actualiza lag por grupo y partición en el camino cableado")
    void processAndCommitUpdatesConsumerLag() throws Exception {
        SimpleMeterRegistry localMetrics = new SimpleMeterRegistry();
        ConsumerLagObserver wiredObserver = new ConsumerLagObserver(localMetrics, new ObservabilityProperties());
        RecordRecoveryService wired =
                new RecordRecoveryService(mapper, validator, kafka, localMetrics, wiredObserver, delays::add);
        TopicPartition partition = new TopicPartition("source", 0);
        @SuppressWarnings("unchecked")
        Consumer<String, byte[]> consumer = mock(Consumer.class);
        when(consumer.assignment()).thenReturn(Set.of(partition));
        when(consumer.position(partition)).thenReturn(3L);
        when(consumer.endOffsets(Set.of(partition))).thenReturn(Map.of(partition, 5L));

        wired.processAndCommit(consumer, validRecord(), "group", event -> { });

        verify(consumer).commitSync(Map.of(partition, new OffsetAndMetadata(3)));
        assertThat(localMetrics.get("events.consumer.lag")
                .tag("group", "group")
                .tag("topic", "source")
                .tag("partition", "0")
                .gauge()
                .value()).isEqualTo(2);
    }

    private ConsumerRecord<String, byte[]> validRecord() throws Exception {
        byte[] bytes = Files.readAllBytes(Path.of("../../shared/contracts/events/examples/wa.message.received.v1.valid.json"));
        JsonNode event = mapper.readTree(bytes);
        ConsumerRecord<String, byte[]> record = new ConsumerRecord<>("source", 0, 2,
                event.path("conversationId").asText(), bytes);
        for (String name : new String[] {"correlationId", "eventType", "eventVersion"}) {
            record.headers().add(name, event.path(name).asText().getBytes(StandardCharsets.UTF_8));
        }
        return record;
    }

    private JsonNode sent() throws Exception {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<ProducerRecord<String, String>> captor = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafka).send(captor.capture());
        assertThat(captor.getValue().topic()).isEqualTo("wa.message.dlq.v1");
        return mapper.readTree(captor.getValue().value());
    }
}
