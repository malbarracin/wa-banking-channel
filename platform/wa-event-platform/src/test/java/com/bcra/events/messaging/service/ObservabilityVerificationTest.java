package com.bcra.events.messaging.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.bcra.events.config.ObservabilityProperties;
import com.bcra.events.contract.service.EventSchemaValidator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.kafka.core.KafkaTemplate;

/** Reproducible verification of publish/consume metrics, lag and correlationId tracing. */
class ObservabilityVerificationTest {

    @Test
    @DisplayName("Tras publicar y consumir se observan métricas, lag y correlationId limpio")
    void showsMetricsLagAndCorrelationTrace() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> kafka = Mockito.mock(KafkaTemplate.class);
        Mockito.when(kafka.send(Mockito.any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture(null));
        EventProducerService producer = new EventProducerService(new EventSchemaValidator(mapper), kafka, metrics);
        RecordRecoveryService recovery =
                new RecordRecoveryService(mapper, new EventSchemaValidator(mapper), kafka, metrics, millis -> { });
        ObservabilityProperties properties = new ObservabilityProperties();
        properties.setLagAlertThreshold(100);
        ConsumerLagObserver lagObserver = new ConsumerLagObserver(metrics, properties);

        JsonNode event = mapper.readTree(Files.readString(Path.of(
                "../../shared/contracts/events/examples/wa.message.received.v1.valid.json")));
        String correlationId = event.path("correlationId").asText();
        AtomicReference<String> observedCorrelation = new AtomicReference<>();

        producer.publish(event).get();
        assertThat(metrics.get("events.publish").tag("result", "success").counter().count()).isEqualTo(1);

        byte[] bytes = event.toString().getBytes(StandardCharsets.UTF_8);
        ConsumerRecord<String, byte[]> record = new ConsumerRecord<>("wa.message.received.v1", 0, 7,
                event.path("conversationId").asText(), bytes);
        for (String name : new String[] {"correlationId", "eventType", "eventVersion"}) {
            record.headers().add(name, event.path(name).asText().getBytes(StandardCharsets.UTF_8));
        }
        recovery.process(record, "verification", value -> observedCorrelation.set(org.slf4j.MDC.get("correlationId")));

        TopicPartition partition = new TopicPartition("wa.message.received.v1", 0);
        @SuppressWarnings("unchecked")
        Consumer<String, byte[]> consumer = Mockito.mock(Consumer.class);
        Mockito.when(consumer.assignment()).thenReturn(Set.of(partition));
        Mockito.when(consumer.position(partition)).thenReturn(8L);
        Mockito.when(consumer.endOffsets(Set.of(partition))).thenReturn(Map.of(partition, 10L));
        lagObserver.observe(consumer, "verification");

        assertThat(observedCorrelation.get()).isEqualTo(correlationId);
        assertThat(org.slf4j.MDC.get("correlationId")).isNull();
        assertThat(metrics.get("events.consume").tag("result", "success").counter().count()).isEqualTo(1);
        assertThat(metrics.get("events.consumer.lag")
                .tag("group", "verification")
                .tag("topic", "wa.message.received.v1")
                .tag("partition", "0")
                .gauge()
                .value()).isEqualTo(2);
    }
}
