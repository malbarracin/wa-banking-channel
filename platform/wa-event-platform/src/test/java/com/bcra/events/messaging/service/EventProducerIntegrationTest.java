package com.bcra.events.messaging.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;

@SpringBootTest(properties = "spring.config.location=file:src/main/resources/application.yml")
@EmbeddedKafka(topics = "wa.message.received.v1", bootstrapServersProperty = "spring.kafka.bootstrap-servers")
class EventProducerIntegrationTest {
    private static final String TOPIC = "wa.message.received.v1";

    @Autowired
    private EventProducerService producer;
    @Autowired
    private ProducerFactory<String, String> producerFactory;
    @Autowired
    private EmbeddedKafkaBroker broker;
    @Autowired
    private ObjectMapper mapper;

    @Test
    @DisplayName("Publica el evento válido con clave y headers coherentes y rechaza el inválido")
    void publishesOnlyValidEventWithMatchingMetadata() throws Exception {
        Map<String, Object> properties = KafkaTestUtils.consumerProps("producer-contract-test", "false", broker);
        properties.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        properties.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        ConsumerFactory<String, String> factory = new DefaultKafkaConsumerFactory<>(properties);
        try (Consumer<String, String> consumer = factory.createConsumer()) {
            broker.consumeFromAnEmbeddedTopic(consumer, TOPIC);
            JsonNode valid = example("valid");
            JsonNode invalid = example("invalid");

            assertThatThrownBy(() -> producer.publish(invalid)).isInstanceOf(IllegalArgumentException.class);
            producer.publish(valid).get(30, TimeUnit.SECONDS);

            ConsumerRecord<String, String> record = KafkaTestUtils.getSingleRecord(consumer, TOPIC,
                    Duration.ofSeconds(30));
            assertThat(mapper.readTree(record.value())).isEqualTo(valid);
            assertThat(record.key()).isEqualTo(valid.path("conversationId").asText());
            for (String header : new String[] {"correlationId", "eventType", "eventVersion"}) {
                assertThat(new String(record.headers().lastHeader(header).value(), StandardCharsets.UTF_8))
                        .isEqualTo(valid.path(header).asText());
            }
            assertThat(consumer.poll(Duration.ofSeconds(1)).count()).isZero();
        }
    }

    @Test
    @DisplayName("Configura el productor con confirmación completa e idempotencia")
    void configuresIdempotentProducer() {
        Map<String, Object> properties = producerFactory.getConfigurationProperties();
        assertThat(properties.get(ProducerConfig.ACKS_CONFIG)).hasToString("all");
        assertThat(properties.get(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG)).hasToString("true");
    }

    private JsonNode example(String validity) throws Exception {
        return mapper.readTree(Files.readString(Path.of("../../shared/contracts/events/examples",
                "wa.message.received.v1." + validity + ".json")));
    }
}
