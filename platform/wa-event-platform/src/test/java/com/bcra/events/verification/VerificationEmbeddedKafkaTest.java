package com.bcra.events.verification;

import static org.assertj.core.api.Assertions.assertThat;

import com.bcra.events.messaging.service.EventProducerService;
import com.bcra.events.messaging.service.RecordRecoveryService;
import com.bcra.events.verification.repository.VerificationRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;

@SpringBootTest(properties = "spring.config.location=file:src/main/resources/application.yml")
@EmbeddedKafka(topics = "wa.message.received.v1", partitions = 3,
        bootstrapServersProperty = "spring.kafka.bootstrap-servers")
class VerificationEmbeddedKafkaTest {
    private static final String TOPIC = "wa.message.received.v1";
    @Autowired
    private EventProducerService producer;
    @Autowired
    private RecordRecoveryService recovery;
    @Autowired
    private ObjectMapper mapper;
    @Autowired
    private EmbeddedKafkaBroker broker;

    @Test
    @DisplayName("Conserva el orden de la conversación y deduplica reentregas")
    void preservesOrderAndDeduplicates() throws Exception {
        String group = UUID.randomUUID().toString();
        Path database = Files.createTempDirectory("verification-embedded-").resolve("effects");
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:file:" + database.toAbsolutePath());
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE TABLE verification_effect (sequence_id BIGINT GENERATED ALWAYS AS IDENTITY, "
                + "consumer_group VARCHAR(100) NOT NULL, event_id VARCHAR(36) NOT NULL, "
                + "conversation_id VARCHAR(200) NOT NULL, UNIQUE (consumer_group, event_id))");
        VerificationRepository repository = new VerificationRepository(jdbc);
        Map<String, Object> properties = Map.of(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, broker.getBrokersAsString(),
                ConsumerConfig.GROUP_ID_CONFIG, group, ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false,
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class);
        ObjectNode event = (ObjectNode) mapper.readTree(Files.readString(Path.of(
                "../../shared/contracts/events/examples/wa.message.received.v1.valid.json")));
        List<String> expected = new ArrayList<>();
        try (KafkaConsumer<String, byte[]> consumer = new KafkaConsumer<>(properties)) {
            consumer.subscribe(List.of(TOPIC));
            for (int index = 0; index < 3; index++) {
                String id = UUID.randomUUID().toString();
                event.put("eventId", id);
                expected.add(id);
                producer.publish(event).get(30, TimeUnit.SECONDS);
            }
            producer.publish(event).get(30, TimeUnit.SECONDS);
            int consumed = 0;
            long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (consumed < 4 && System.nanoTime() < deadline) {
                for (ConsumerRecord<String, byte[]> record : consumer.poll(Duration.ofMillis(250))) {
                    recovery.processAndCommit(consumer, record, group, value -> repository.apply(group,
                            value.path("eventId").asText(), value.path("conversationId").asText()));
                    consumed++;
                }
            }
            assertThat(consumed).isEqualTo(4);
            assertThat(repository.events(group)).containsExactlyElementsOf(expected);
        }
    }
}
