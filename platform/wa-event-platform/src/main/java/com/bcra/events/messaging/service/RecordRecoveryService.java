package com.bcra.events.messaging.service;

import com.bcra.events.contract.service.EventSchemaValidator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

/**
 * Procesa un registro de forma síncrona (reintentos bloqueantes y DLQ). Quien llama solo puede confirmar el
 * offset después de que este método retorne sin dejar el registro pendiente.
 */
@Service
public class RecordRecoveryService {
    private static final Logger LOG = LoggerFactory.getLogger(RecordRecoveryService.class);
    private static final long[] DELAYS = {1000, 5000, 30000};
    private static final String DLQ = "wa.message.dlq.v1";
    private static final int MAX_ORIGINAL_BASE64_LENGTH = 1_398_104;
    private final ObjectMapper mapper;
    private final EventSchemaValidator validator;
    private final KafkaTemplate<String, String> kafka;
    private final MeterRegistry metrics;
    private final ConsumerLagObserver lagObserver;
    private final Sleeper sleeper;

    @Autowired
    public RecordRecoveryService(ObjectMapper mapper, EventSchemaValidator validator, KafkaTemplate<String, String> kafka,
            MeterRegistry metrics, ConsumerLagObserver lagObserver) {
        this(mapper, validator, kafka, metrics, lagObserver, Thread::sleep);
    }

    RecordRecoveryService(ObjectMapper mapper, EventSchemaValidator validator, KafkaTemplate<String, String> kafka,
            MeterRegistry metrics, ConsumerLagObserver lagObserver, Sleeper sleeper) {
        this.mapper = mapper;
        this.validator = validator;
        this.kafka = kafka;
        this.metrics = metrics;
        this.lagObserver = lagObserver;
        this.sleeper = sleeper;
    }

    /** Validates and applies an effect, or confirms DLQ publication before returning. */
    public void process(ConsumerRecord<String, byte[]> record, String group, Effect effect) {
        String correlationId = headerValue(record, "correlationId");
        try {
            if (correlationId != null) {
                MDC.put("correlationId", correlationId);
            }
            JsonNode event;
            try {
                event = mapper.readTree(record.value());
                validator.validate(event);
                if (!event.path("conversationId").asText().equals(record.key())) {
                    throw new IllegalArgumentException("Invalid key");
                }
                for (String name : new String[] {"correlationId", "eventType", "eventVersion"}) {
                    Header header = record.headers().lastHeader(name);
                    if (header == null
                            || !event.path(name).asText().equals(new String(header.value(), StandardCharsets.UTF_8))) {
                        throw new IllegalArgumentException("Invalid header");
                    }
                }
                if (correlationId == null) {
                    correlationId = event.path("correlationId").asText(null);
                    if (correlationId != null) {
                        MDC.put("correlationId", correlationId);
                    }
                }
            } catch (IOException | IllegalArgumentException exception) {
                metrics.counter("events.consume", "result", "error").increment();
                publishDeadLetter(record, group, "INVALID_EVENT", 1);
                return;
            }
            for (int attempt = 1; attempt <= DELAYS.length + 1; attempt++) {
                try {
                    effect.apply(event);
                    metrics.counter("events.consume", "result", "success").increment();
                    LOG.info("Event consumed");
                    return;
                } catch (RuntimeException exception) {
                    if (attempt > DELAYS.length) {
                        metrics.counter("events.consume", "result", "error").increment();
                        publishDeadLetter(record, group, "PROCESSING_FAILED", attempt);
                        return;
                    }
                    metrics.counter("events.retry").increment();
                    LOG.warn("Transient consume failure; retrying attempt={}", attempt);
                    try {
                        sleeper.sleep(DELAYS[attempt - 1]);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("Recovery interrupted; offset remains pending", interrupted);
                    }
                }
            }
        } finally {
            MDC.remove("correlationId");
        }
    }

    /** Processes a polled record and commits it only after its effect or DLQ publication succeeds. */
    public void processAndCommit(Consumer<String, byte[]> consumer, ConsumerRecord<String, byte[]> record,
            String group, Effect effect) {
        TopicPartition partition = new TopicPartition(record.topic(), record.partition());
        try {
            lagObserver.observe(consumer, group);
            process(record, group, effect);
            consumer.commitSync(Map.of(partition, new OffsetAndMetadata(record.offset() + 1)));
        } catch (RuntimeException exception) {
            consumer.seek(partition, record.offset());
            throw exception;
        }
    }

    private void publishDeadLetter(ConsumerRecord<String, byte[]> record, String group, String error, int attempts) {
        long encodedLength = 4L * ((record.value().length + 2L) / 3L);
        if (encodedLength > MAX_ORIGINAL_BASE64_LENGTH) {
            metrics.counter("events.dlq", "result", "error").increment();
            metrics.counter("events.alert.dlq_publish_failed").increment();
            LOG.error("DLQ record exceeds contract limit; source offset remains pending");
            throw new IllegalStateException("DLQ record exceeds contract limit");
        }
        ObjectNode body = mapper.createObjectNode();
        body.put("originalBase64", Base64.getEncoder().encodeToString(record.value()));
        body.put("sourceTopic", record.topic());
        body.put("sourcePartition", record.partition());
        body.put("sourceOffset", record.offset());
        body.put("consumerGroup", group);
        body.put("errorCode", error);
        body.put("attempts", attempts);
        try {
            kafka.send(new ProducerRecord<>(DLQ, record.key(), body.toString())).get(30, TimeUnit.SECONDS);
            metrics.counter("events.dlq", "result", "success").increment();
            LOG.warn("Event sent to DLQ errorCode={} attempts={}", error, attempts);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            alertDlqFailure();
            throw new IllegalStateException("DLQ publication interrupted", exception);
        } catch (ExecutionException | TimeoutException | RuntimeException exception) {
            alertDlqFailure();
            throw new IllegalStateException("DLQ publication failed", exception);
        }
    }

    private void alertDlqFailure() {
        metrics.counter("events.dlq", "result", "error").increment();
        metrics.counter("events.alert.dlq_publish_failed").increment();
        LOG.error("DLQ publication failed; source offset remains pending");
    }

    private static String headerValue(ConsumerRecord<String, byte[]> record, String name) {
        Header header = record.headers().lastHeader(name);
        if (header == null) {
            return null;
        }
        return new String(header.value(), StandardCharsets.UTF_8);
    }

    /** Effect must atomically deduplicate eventId and persist its local change. */
    @FunctionalInterface
    public interface Effect {
        void apply(JsonNode event);
    }

    @FunctionalInterface
    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }
}
