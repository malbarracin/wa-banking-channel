package com.bcra.events.messaging.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bcra.events.config.ObservabilityProperties;
import com.bcra.events.contract.service.EventSchemaValidator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;

/** Reproducible verification of publish/consume metrics, lag, errors and correlationId tracing. */
class ObservabilityVerificationTest {

    @Test
    @DisplayName("Tras publicar y consumir se observan métricas, lag, errores y correlationId limpio")
    void showsMetricsLagErrorsAndCorrelationTrace() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> kafka = Mockito.mock(KafkaTemplate.class);
        CompletableFuture<org.springframework.kafka.support.SendResult<String, String>> success =
                new CompletableFuture<>();
        CompletableFuture<org.springframework.kafka.support.SendResult<String, String>> failure =
                new CompletableFuture<>();
        Mockito.when(kafka.send(Mockito.any(ProducerRecord.class)))
                .thenReturn(success, failure, CompletableFuture.completedFuture(null));
        EventProducerService producer = new EventProducerService(new EventSchemaValidator(mapper), kafka, metrics);
        ObservabilityProperties properties = new ObservabilityProperties();
        properties.setLagAlertThreshold(100);
        ConsumerLagObserver lagObserver = new ConsumerLagObserver(metrics, properties);
        RecordRecoveryService recovery = new RecordRecoveryService(
                mapper, new EventSchemaValidator(mapper), kafka, metrics, lagObserver, millis -> { });

        ListAppender<ILoggingEvent> producerLogs = attachAppender(EventProducerService.class);
        ListAppender<ILoggingEvent> recoveryLogs = attachAppender(RecordRecoveryService.class);

        JsonNode event = mapper.readTree(Files.readString(Path.of(
                "../../shared/contracts/events/examples/wa.message.received.v1.valid.json")));
        String correlationId = event.path("correlationId").asText();
        String payloadMarker = event.path("payload").path("testValue").asText();
        AtomicReference<String> observedCorrelation = new AtomicReference<>();

        producer.publish(event);
        producer.publish(event);
        success.complete(null);
        failure.completeExceptionally(new IllegalStateException("broker-secret-token-xyz"));
        assertThat(metrics.get("events.publish").tag("result", "success").counter().count()).isEqualTo(1);
        assertThat(metrics.get("events.publish").tag("result", "error").counter().count()).isEqualTo(1);

        byte[] bytes = event.toString().getBytes(StandardCharsets.UTF_8);
        ConsumerRecord<String, byte[]> record = new ConsumerRecord<>("wa.message.received.v1", 0, 7,
                event.path("conversationId").asText(), bytes);
        for (String name : new String[] {"correlationId", "eventType", "eventVersion"}) {
            record.headers().add(name, event.path(name).asText().getBytes(StandardCharsets.UTF_8));
        }
        TopicPartition partition = new TopicPartition("wa.message.received.v1", 0);
        @SuppressWarnings("unchecked")
        Consumer<String, byte[]> consumer = Mockito.mock(Consumer.class);
        Mockito.when(consumer.assignment()).thenReturn(Set.of(partition));
        Mockito.when(consumer.position(partition)).thenReturn(8L);
        Mockito.when(consumer.endOffsets(Set.of(partition))).thenReturn(Map.of(partition, 10L));
        AtomicInteger attempts = new AtomicInteger();
        recovery.processAndCommit(consumer, record, "verification", value -> {
            observedCorrelation.set(org.slf4j.MDC.get("correlationId"));
            if (attempts.incrementAndGet() == 1) {
                throw new IllegalStateException("transient");
            }
        });

        assertThat(observedCorrelation.get()).isEqualTo(correlationId);
        assertThat(org.slf4j.MDC.get("correlationId")).isNull();
        assertThat(metrics.get("events.retry").counter().count()).isEqualTo(1);
        assertThat(metrics.get("events.consume").tag("result", "success").counter().count()).isEqualTo(1);
        assertThat(metrics.get("events.consumer.lag")
                .tag("group", "verification")
                .tag("topic", "wa.message.received.v1")
                .tag("partition", "0")
                .gauge()
                .value()).isEqualTo(2);

        assertLogSafe(producerLogs.list, payloadMarker, "broker-secret-token-xyz", event.toString());
        assertLogSafe(recoveryLogs.list, payloadMarker, "broker-secret-token-xyz", event.toString());
    }

    @Test
    @DisplayName("Fallo de publicación a DLQ incrementa alerta y deja el offset pendiente")
    void dlqPublishFailureRaisesAlertMetric() {
        ObjectMapper mapper = new ObjectMapper();
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> kafka = Mockito.mock(KafkaTemplate.class);
        Mockito.when(kafka.send(Mockito.any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("dlq-unavailable")));
        ConsumerLagObserver lagObserver = new ConsumerLagObserver(metrics, new ObservabilityProperties());
        RecordRecoveryService recovery = new RecordRecoveryService(
                mapper, new EventSchemaValidator(mapper), kafka, metrics, lagObserver, millis -> { });

        assertThatThrownBy(() -> recovery.process(
                new ConsumerRecord<>("wa.message.received.v1", 0, 2, "key", new byte[] {1}),
                "verification",
                event -> { })).isInstanceOf(IllegalStateException.class);

        assertThat(metrics.get("events.dlq").tag("result", "error").counter().count()).isEqualTo(1);
        assertThat(metrics.get("events.alert.dlq_publish_failed").counter().count()).isEqualTo(1);
        assertThat(org.slf4j.MDC.get("correlationId")).isNull();
    }

    private static ListAppender<ILoggingEvent> attachAppender(Class<?> type) {
        Logger logger = (Logger) LoggerFactory.getLogger(type);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        return appender;
    }

    private static void assertLogSafe(List<ILoggingEvent> events, String... forbidden) {
        assertThat(events).isNotEmpty();
        for (ILoggingEvent event : events) {
            String message = event.getFormattedMessage();
            assertThat(message).doesNotContain(forbidden);
            if (event.getThrowableProxy() != null) {
                assertThat(event.getThrowableProxy().getMessage()).doesNotContain(forbidden);
            }
        }
    }
}
