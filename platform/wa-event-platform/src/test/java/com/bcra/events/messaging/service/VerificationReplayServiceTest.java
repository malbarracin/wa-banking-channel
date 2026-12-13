package com.bcra.events.messaging.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bcra.events.contract.service.EventSchemaValidator;
import com.bcra.events.messaging.repository.JdbcReplayAuditRepository;
import com.bcra.events.verification.repository.VerificationRepository;
import com.bcra.events.verification.service.VerificationConsumer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.MockConsumer;
import org.apache.kafka.clients.consumer.OffsetResetStrategy;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.security.oauth2.jwt.Jwt;

class VerificationReplayServiceTest {
    private static final String GROUP = "verification";

    @Test
    @DisplayName("Un evento ya aplicado por el consumidor no se vuelve a aplicar al reprocesar desde DLQ")
    void previouslyAppliedEventIsNotReappliedOnReplay() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        EventSchemaValidator validator = new EventSchemaValidator(mapper);
        byte[] original = Files.readAllBytes(Path.of(
                "../../shared/contracts/events/examples/wa.message.received.v1.valid.json"));
        var event = mapper.readTree(original);
        ObjectNode dlq = mapper.createObjectNode();
        dlq.put("consumerGroup", GROUP);
        dlq.put("sourceTopic", "wa.message.received.v1");
        dlq.put("sourcePartition", 0);
        dlq.put("sourceOffset", 3);
        dlq.put("originalBase64", Base64.getEncoder().encodeToString(original));
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setUrl("jdbc:h2:mem:verification-replay-shared;MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        dataSource.setUsername("sa");
        new ResourceDatabasePopulator(new ClassPathResource("db/replay/V1__replay_audit.sql"),
                new ClassPathResource("db/replay/V2__verification_effect.sql")).execute(dataSource);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        VerificationRepository repository = new VerificationRepository(jdbc);
        VerificationConsumer verificationConsumer = new VerificationConsumer(GROUP, mapper, validator, repository);
        ConsumerRecord<String, String> inbound = new ConsumerRecord<>(
                "wa.message.received.v1", 0, 3L, event.path("conversationId").asText(), new String(original,
                StandardCharsets.UTF_8));
        for (String name : new String[] {"correlationId", "eventType", "eventVersion"}) {
            inbound.headers().add(name, event.path(name).asText().getBytes(StandardCharsets.UTF_8));
        }
        verificationConsumer.consume(inbound);

        OidcSupportIdentity identity = new OidcSupportIdentity(token -> Jwt.withTokenValue(token)
                .header("alg", "none").subject("support").claim("roles", List.of("support-replay"))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build(), "support-replay");
        ReplayService replay = new ReplayService(mapper, validator, identity,
                new JdbcReplayAuditRepository(jdbc), Clock.systemUTC(), true);
        @SuppressWarnings("unchecked")
        ConsumerFactory<String, String> factory = mock(ConsumerFactory.class);
        when(factory.createConsumer()).thenAnswer(invocation -> dlqConsumer(dlq.toString()));
        VerificationReplayService action = new VerificationReplayService(factory, mapper, identity, replay,
                repository, new JdbcReplayAuditRepository(jdbc), GROUP);

        action.replay("token", 0, 7, "INC-1");
        action.replay("token", 0, 7, "INC-1");

        assertThat(repository.events(GROUP)).containsExactly(event.path("eventId").asText());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM verification_effect", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT result FROM replay_audit ORDER BY id", String.class))
                .containsExactly("LOOKUP", "STARTED", "COMPLETED", "LOOKUP", "STARTED", "COMPLETED");
        assertThat(jdbc.queryForObject("SELECT correlation_id FROM replay_audit WHERE result = 'COMPLETED' LIMIT 1",
                String.class)).isEqualTo(event.path("correlationId").asText());
    }

    private MockConsumer<String, String> dlqConsumer(String body) {
        MockConsumer<String, String> consumer = new MockConsumer<>(OffsetResetStrategy.EARLIEST);
        TopicPartition partition = new TopicPartition("wa.message.dlq.v1", 0);
        consumer.updateBeginningOffsets(Map.of(partition, 0L));
        consumer.schedulePollTask(() -> consumer.addRecord(new ConsumerRecord<>(partition.topic(), 0, 7L, "key", body)));
        return consumer;
    }
}
