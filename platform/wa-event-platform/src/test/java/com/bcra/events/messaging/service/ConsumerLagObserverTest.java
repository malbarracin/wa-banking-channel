package com.bcra.events.messaging.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bcra.events.config.ObservabilityProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ConsumerLagObserverTest {

    @Test
    @DisplayName("Expone lag por grupo y partición y alerta cuando se sostiene")
    void recordsLagAndAlertsWhenSustained() {
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        ObservabilityProperties properties = new ObservabilityProperties();
        properties.setLagAlertThreshold(5);
        properties.setLagAlertSustainedMs(1_000);
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-01-01T00:00:00Z"));
        Clock clock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };
        ConsumerLagObserver observer = new ConsumerLagObserver(metrics, properties, clock);
        TopicPartition partition = new TopicPartition("wa.message.received.v1", 0);
        @SuppressWarnings("unchecked")
        Consumer<String, byte[]> consumer = mock(Consumer.class);
        when(consumer.assignment()).thenReturn(Set.of(partition));
        when(consumer.position(partition)).thenReturn(10L);
        when(consumer.endOffsets(Set.of(partition))).thenReturn(Map.of(partition, 25L));

        observer.observe(consumer, "verification");
        assertThat(metrics.get("events.consumer.lag")
                .tag("group", "verification")
                .tag("topic", "wa.message.received.v1")
                .tag("partition", "0")
                .gauge()
                .value()).isEqualTo(15);
        assertThat(metrics.find("events.alert.lag_sustained").counter()).isNull();

        now.set(Instant.parse("2026-01-01T00:00:02Z"));
        observer.observe(consumer, "verification");
        assertThat(metrics.get("events.alert.lag_sustained").counter().count()).isEqualTo(1);
    }
}
