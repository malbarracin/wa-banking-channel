package com.bcra.events.messaging.service;

import com.bcra.events.config.ObservabilityProperties;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import java.time.Clock;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Registra el lag del consumidor por grupo y partición y dispara la alerta de lag sostenido. */
@Service
public class ConsumerLagObserver {

    private static final Logger LOGGER = LoggerFactory.getLogger(ConsumerLagObserver.class);

    private final MeterRegistry metrics;
    private final ObservabilityProperties properties;
    private final Clock clock;
    private final Map<String, AtomicLong> lagValues = new ConcurrentHashMap<>();
    private final Map<String, Long> lagExceededSince = new ConcurrentHashMap<>();

    @Autowired
    public ConsumerLagObserver(MeterRegistry metrics, ObservabilityProperties properties) {
        this(metrics, properties, Clock.systemUTC());
    }

    ConsumerLagObserver(MeterRegistry metrics, ObservabilityProperties properties, Clock clock) {
        this.metrics = metrics;
        this.properties = properties;
        this.clock = clock;
    }

    /** Updates lag gauges for the consumer assignment and evaluates the sustained-lag alert. */
    public void observe(Consumer<?, ?> consumer, String group) {
        Set<TopicPartition> assignment = consumer.assignment();
        if (assignment.isEmpty()) {
            return;
        }
        Map<TopicPartition, Long> endOffsets = consumer.endOffsets(assignment);
        for (TopicPartition partition : assignment) {
            long lag = Math.max(0L, endOffsets.get(partition) - consumer.position(partition));
            String key = group + "|" + partition.topic() + "|" + partition.partition();
            AtomicLong value = lagValues.computeIfAbsent(key, ignored -> {
                AtomicLong gauge = new AtomicLong();
                metrics.gauge("events.consumer.lag", Tags.of(
                        "group", group,
                        "topic", partition.topic(),
                        "partition", Integer.toString(partition.partition())), gauge);
                return gauge;
            });
            value.set(lag);
            evaluateLagAlert(group, partition, lag);
        }
    }

    private void evaluateLagAlert(String group, TopicPartition partition, long lag) {
        String key = group + "|" + partition.topic() + "|" + partition.partition();
        long now = clock.millis();
        if (lag < properties.getLagAlertThreshold()) {
            lagExceededSince.remove(key);
            return;
        }
        long since = lagExceededSince.computeIfAbsent(key, ignored -> now);
        if (now - since < properties.getLagAlertSustainedMs()) {
            return;
        }
        metrics.counter("events.alert.lag_sustained").increment();
        LOGGER.warn("Sustained consumer lag alert group={} topic={} partition={} lag={}",
                group, partition.topic(), partition.partition(), lag);
        lagExceededSince.put(key, now);
    }
}
