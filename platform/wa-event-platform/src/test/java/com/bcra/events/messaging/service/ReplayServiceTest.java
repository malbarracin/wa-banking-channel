package com.bcra.events.messaging.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bcra.events.contract.service.EventSchemaValidator;
import com.bcra.events.messaging.dto.ReplayCommand;
import com.bcra.events.messaging.repository.JdbcReplayAuditRepository;
import com.bcra.events.messaging.repository.ReplayAuditRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

class ReplayServiceTest {
    private static final Instant FIXED = Instant.parse("2026-12-13T20:00:00Z");
    private static final String SUPPORT_TOKEN = "support-token";
    private static final String OTHER_TOKEN = "other-token";

    private final ObjectMapper mapper = new ObjectMapper();
    private final EventSchemaValidator validator = new EventSchemaValidator(mapper);
    private JdbcTemplate jdbc;
    private ReplayService service;

    @BeforeEach
    void setUp() {
        DataSource dataSource = memoryDatabase();
        ResourceDatabasePopulator populator = new ResourceDatabasePopulator(new ClassPathResource("db/replay/V1__replay_audit.sql"));
        populator.execute(dataSource);
        jdbc = new JdbcTemplate(dataSource);
        ReplayAuditRepository audit = new JdbcReplayAuditRepository(jdbc);
        OidcSupportIdentity identity = new OidcSupportIdentity(decoder(), "support-replay");
        service = new ReplayService(mapper, validator, identity, audit, Clock.fixed(FIXED, ZoneOffset.UTC), true);
    }

    @Test
    @DisplayName("El reproceso autorizado conserva identificadores, audita e idempotencia evita duplicar el efecto")
    void authorizedReplayPreservesIdentifiersAuditsAndDeduplicates() throws Exception {
        JsonNode event = mapper.readTree(Files.readString(Path.of(
                "../../shared/contracts/events/examples/wa.message.received.v1.valid.json")));
        ReplayCommand command = new ReplayCommand(SUPPORT_TOKEN, deadLetter(mapper.writeValueAsBytes(event)), "CASE-1");
        Set<String> processed = new HashSet<>();
        List<JsonNode> effects = new ArrayList<>();
        RecordRecoveryService.Effect effect = value -> {
            if (processed.add(value.path("eventId").asText())) {
                effects.add(value);
            }
        };

        service.replay(command, effect);
        service.replay(command, effect);

        assertThat(effects).hasSize(1);
        for (String field : List.of("eventId", "conversationId", "correlationId")) {
            assertThat(effects.getFirst().path(field)).isEqualTo(event.path(field));
        }
        List<String> results = jdbc.queryForList("select result from replay_audit order by id", String.class);
        assertThat(results).containsExactly("STARTED", "COMPLETED", "STARTED", "COMPLETED");
        assertThat(jdbc.queryForObject("select actor_subject from replay_audit where id = 1", String.class))
                .isEqualTo("support-user");
        assertThat(jdbc.queryForObject("select event_id from replay_audit where result = 'COMPLETED' limit 1",
                String.class)).isEqualTo(event.path("eventId").asText());
    }

    @Test
    @DisplayName("Rechaza token sin rol de soporte y registros inválidos sin aplicar efecto")
    void rejectsUnauthorizedAndInvalidWithoutEffect() {
        List<JsonNode> effects = new ArrayList<>();
        JsonNode invalid = deadLetter("not-json".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> service.replay(new ReplayCommand(OTHER_TOKEN, invalid, "CASE-2"), effects::add))
                .isInstanceOf(SecurityException.class);
        assertThat(jdbc.queryForList("select id from replay_audit", Long.class)).isEmpty();

        assertThatThrownBy(() -> service.replay(new ReplayCommand(SUPPORT_TOKEN, invalid, "CASE-2"), effects::add))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(effects).isEmpty();
        assertThat(jdbc.queryForList("select result from replay_audit order by id", String.class))
                .containsExactly("STARTED", "INVALID");
    }

    @Test
    @DisplayName("No ejecuta el efecto si falla el registro inicial de auditoría")
    void rejectsWhenInitialAuditFails() throws Exception {
        byte[] original = Files.readAllBytes(Path.of(
                "../../shared/contracts/events/examples/wa.message.received.v1.valid.json"));
        ReplayAuditRepository failing = entry -> {
            throw new IllegalStateException("Audit unavailable");
        };
        ReplayService failingService = new ReplayService(
                mapper, validator, new OidcSupportIdentity(decoder(), "support-replay"), failing,
                Clock.fixed(FIXED, ZoneOffset.UTC), true);
        List<JsonNode> effects = new ArrayList<>();

        assertThatThrownBy(() -> failingService.replay(
                        new ReplayCommand(SUPPORT_TOKEN, deadLetter(original), "CASE-3"), effects::add))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("audit");
        assertThat(effects).isEmpty();
    }

    @Test
    @DisplayName("Rechaza comandos sin token o referencia de diagnóstico")
    void rejectsBlankCommandFields() {
        assertThatThrownBy(() -> new ReplayCommand(" ", deadLetter("{}".getBytes(StandardCharsets.UTF_8)), "CASE"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ReplayCommand(SUPPORT_TOKEN, deadLetter("{}".getBytes(StandardCharsets.UTF_8)), " "))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("Sin OIDC ni auditoría configurados el reproceso permanece deshabilitado")
    void disabledRejectsWithoutAutomaticReplay() throws Exception {
        byte[] original = Files.readAllBytes(Path.of(
                "../../shared/contracts/events/examples/wa.message.received.v1.valid.json"));
        ReplayService disabled = ReplayService.disabled(mapper, validator);
        List<JsonNode> effects = new ArrayList<>();

        assertThatThrownBy(() -> disabled.replay(
                        new ReplayCommand(SUPPORT_TOKEN, deadLetter(original), "CASE-4"), effects::add))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("disabled");
        assertThat(effects).isEmpty();
    }

    private static DataSource memoryDatabase() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setUrl("jdbc:h2:mem:replay-" + System.nanoTime() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        dataSource.setUsername("sa");
        dataSource.setPassword("");
        return dataSource;
    }

    private static JwtDecoder decoder() {
        return token -> {
            String subject = SUPPORT_TOKEN.equals(token) ? "support-user" : "other-user";
            List<String> roles = SUPPORT_TOKEN.equals(token) ? List.of("support-replay") : List.of("viewer");
            return Jwt.withTokenValue(token)
                    .header("alg", "none")
                    .subject(subject)
                    .claim("roles", roles)
                    .issuedAt(FIXED)
                    .expiresAt(FIXED.plusSeconds(300))
                    .build();
        };
    }

    private ObjectNode deadLetter(byte[] original) {
        ObjectNode deadLetter = mapper.createObjectNode();
        deadLetter.put("sourceTopic", "wa.message.received.v1");
        deadLetter.put("sourcePartition", 0);
        deadLetter.put("sourceOffset", 1);
        deadLetter.put("originalBase64", Base64.getEncoder().encodeToString(original));
        return deadLetter;
    }
}
