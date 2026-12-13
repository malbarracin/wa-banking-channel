package com.bcra.events.verification;

import static org.assertj.core.api.Assertions.assertThat;

import com.bcra.events.contract.service.EventSchemaValidator;
import com.bcra.events.messaging.service.EventProducerService;
import com.bcra.events.verification.repository.VerificationRepository;
import com.bcra.events.verification.service.VerificationConsumer;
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
import org.apache.kafka.common.serialization.StringDeserializer;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@SpringBootTest(properties = "spring.config.location=file:src/main/resources/application.yml")
@Testcontainers(disabledWithoutDocker = true)
class VerificationIntegrationTest {
    private static final String TOPIC = "wa.message.received.v1";
    @Container
    static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.7.1"))
            .withKraft();
    @Autowired
    private EventProducerService producer;
    @Autowired
    private EventSchemaValidator validator;
    @Autowired
    private ObjectMapper mapper;

    @DynamicPropertySource
    static void kafkaProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @Test
    @DisplayName("Conserva el orden y aplica una sola vez cada evento reentregado")
    void preservesOrderAndDeduplicatesRedelivery() throws Exception {
        String group = UUID.randomUUID().toString();
        JdbcDataSource dataSource = new JdbcDataSource();
        Path database = Files.createTempDirectory("verification-db-").resolve("effects");
        dataSource.setURL("jdbc:h2:file:" + database.toAbsolutePath());
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE TABLE verification_effect (sequence_id BIGINT GENERATED ALWAYS AS IDENTITY, "
                + "consumer_group VARCHAR(100) NOT NULL, event_id VARCHAR(36) NOT NULL, "
                + "conversation_id VARCHAR(200) NOT NULL, UNIQUE (consumer_group, event_id))");
        VerificationRepository repository = new VerificationRepository(jdbc);
        VerificationConsumer handler = new VerificationConsumer(group, mapper, validator, repository);
        Map<String, Object> config = Map.of(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, group, ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false,
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        ObjectNode event = (ObjectNode) mapper.readTree(Files.readString(Path.of(
                "../../shared/contracts/events/examples/wa.message.received.v1.valid.json")));
        List<String> expected = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(config)) {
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
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(250))) {
                    handler.consume(record);
                    consumer.commitSync(Map.of(new org.apache.kafka.common.TopicPartition(record.topic(),
                            record.partition()), new org.apache.kafka.clients.consumer.OffsetAndMetadata(record.offset() + 1)));
                    consumed++;
                }
            }
            assertThat(consumed).isEqualTo(4);
            assertThat(repository.events(group)).containsExactlyElementsOf(expected);
        }
    }
}
