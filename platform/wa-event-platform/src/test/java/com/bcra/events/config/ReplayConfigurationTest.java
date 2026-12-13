package com.bcra.events.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bcra.events.contract.service.EventSchemaValidator;
import com.bcra.events.messaging.dto.ReplayAuditEntry;
import com.bcra.events.messaging.repository.ReplayAuditRepository;
import com.bcra.events.messaging.service.OidcSupportIdentity;
import com.bcra.events.messaging.service.ReplayService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

class ReplayConfigurationTest {
    private final ReplayConfiguration configuration = new ReplayConfiguration();
    private final ObjectMapper mapper = new ObjectMapper();
    private final EventSchemaValidator validator = new EventSchemaValidator(mapper);

    @Test
    @DisplayName("Arma el datasource de auditoría y persiste una fila")
    void buildsDatasourceAndAuditRepository() {
        DataSource dataSource = configuration.replayDataSource(properties());
        new ResourceDatabasePopulator(new ClassPathResource("db/replay/V1__replay_audit.sql")).execute(dataSource);
        JdbcTemplate jdbc = configuration.replayJdbcTemplate(dataSource);
        ReplayAuditRepository audit = new com.bcra.events.messaging.repository.JdbcReplayAuditRepository(jdbc);

        audit.append(new ReplayAuditEntry(
                Instant.parse("2026-12-13T20:00:00Z"),
                "support-user",
                "wa.message.received.v1",
                0,
                1L,
                "event-1",
                "conv-1",
                "corr-1",
                "CASE-9",
                "STARTED"));

        assertThat(jdbc.queryForObject("select count(*) from replay_audit", Integer.class)).isEqualTo(1);
    }

    @Test
    @DisplayName("Exige URL y usuario de base al habilitar el reproceso")
    void rejectsIncompleteDatasourceSettings() {
        ReplayProperties properties = properties();
        properties.getDatasource().setUrl("");
        assertThatThrownBy(() -> configuration.replayDataSource(properties))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("datasource.url");
        properties.getDatasource().setUrl("jdbc:h2:mem:x");
        properties.getDatasource().setUsername(" ");
        assertThatThrownBy(() -> configuration.replayDataSource(properties))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("datasource.username");
    }

    @Test
    @DisplayName("Cablea identidad OIDC y servicios habilitado o deshabilitado")
    void wiresIdentityAndReplayServices() {
        JwtDecoder decoder = token -> Jwt.withTokenValue(token)
                .header("alg", "none")
                .subject("support-user")
                .claim("roles", List.of("support-replay"))
                .issuedAt(Instant.parse("2026-12-13T20:00:00Z"))
                .expiresAt(Instant.parse("2026-12-13T20:05:00Z"))
                .build();
        OidcSupportIdentity identity = configuration.oidcSupportIdentity(decoder, properties());
        assertThat(identity.authenticate("token").subject()).isEqualTo("support-user");

        ReplayAuditRepository audit = entry -> { };
        ReplayService enabled = configuration.enabledReplayService(mapper, validator, identity, audit);
        ReplayService disabled = configuration.disabledReplayService(mapper, validator);
        assertThat(enabled).isNotNull();
        assertThat(disabled).isNotNull();
    }

    @Test
    @DisplayName("Exige emisor y audiencia OIDC al crear el decodificador")
    void rejectsIncompleteOidcSettings() {
        ReplayProperties properties = properties();
        properties.getOidc().setIssuerUri("");
        assertThatThrownBy(() -> configuration.replayJwtDecoder(properties))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("issuer-uri");
        properties.getOidc().setIssuerUri("https://issuer.example");
        properties.getOidc().setAudience("");
        assertThatThrownBy(() -> configuration.replayJwtDecoder(properties))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("audience");
    }

    @Test
    @DisplayName("Exige usuario de migración distinto del de ejecución")
    void rejectsSameMigrationAndRuntimeUser() {
        ReplayProperties properties = properties();
        properties.getMigration().setUsername(properties.getDatasource().getUsername());
        properties.getMigration().setPassword("migration-secret");
        assertThatThrownBy(() -> configuration.replayFlyway(properties))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must differ");
    }

    @Test
    @DisplayName("El repositorio de verificación usa el mismo JdbcTemplate que la auditoría")
    void verificationRepositorySharesReplayJdbcTemplate() {
        DataSource dataSource = configuration.replayDataSource(properties());
        new ResourceDatabasePopulator(
                new ClassPathResource("db/replay/V1__replay_audit.sql"),
                new ClassPathResource("db/replay/V2__verification_effect.sql")).execute(dataSource);
        JdbcTemplate jdbc = configuration.replayJdbcTemplate(dataSource);
        var repository = configuration.verificationRepository(jdbc, null);
        repository.apply("verification", "event-shared", "conv-shared");
        assertThat(jdbc.queryForObject(
                "select count(*) from verification_effect where event_id = ?", Integer.class, "event-shared"))
                .isEqualTo(1);
    }

    private static ReplayProperties properties() {
        ReplayProperties properties = new ReplayProperties();
        properties.setEnabled(true);
        properties.getOidc().setIssuerUri("https://issuer.example");
        properties.getOidc().setAudience("wa-event-platform");
        properties.getOidc().setSupportRole("support-replay");
        properties.getDatasource().setUrl("jdbc:h2:mem:replay-config-" + System.nanoTime()
                + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        properties.getDatasource().setUsername("sa");
        properties.getDatasource().setPassword("");
        properties.getMigration().setUsername("flyway");
        properties.getMigration().setPassword("flyway-secret");
        return properties;
    }
}
