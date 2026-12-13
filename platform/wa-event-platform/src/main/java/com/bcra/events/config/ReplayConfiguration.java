package com.bcra.events.config;

import com.bcra.events.contract.service.EventSchemaValidator;
import com.bcra.events.messaging.repository.JdbcReplayAuditRepository;
import com.bcra.events.messaging.repository.ReplayAuditRepository;
import com.bcra.events.messaging.service.OidcSupportIdentity;
import com.bcra.events.messaging.service.ReplayService;
import com.bcra.events.messaging.service.VerificationReplayService;
import com.bcra.events.verification.repository.VerificationRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.List;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/** Wires authorized replay only when explicitly enabled with OIDC and PostgreSQL settings. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ReplayProperties.class)
public class ReplayConfiguration {

    @Bean
    @ConditionalOnProperty(prefix = "events.replay", name = "enabled", havingValue = "true")
    DataSource replayDataSource(ReplayProperties properties) {
        ReplayProperties.Datasource datasource = properties.getDatasource();
        requireConfigured(datasource.getUrl(), "events.replay.datasource.url");
        requireConfigured(datasource.getUsername(), "events.replay.datasource.username");
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setUrl(datasource.getUrl());
        dataSource.setUsername(datasource.getUsername());
        dataSource.setPassword(datasource.getPassword());
        return dataSource;
    }

    @Bean
    @ConditionalOnProperty(prefix = "events.replay", name = "enabled", havingValue = "true")
    Flyway replayFlyway(ReplayProperties properties) {
        ReplayProperties.Datasource runtime = properties.getDatasource();
        ReplayProperties.Datasource migration = properties.getMigration();
        requireConfigured(runtime.getUrl(), "events.replay.datasource.url");
        requireConfigured(migration.getUsername(), "events.replay.migration.username");
        requireConfigured(migration.getPassword(), "events.replay.migration.password");
        if (migration.getUsername().equals(runtime.getUsername())) {
            throw new IllegalStateException("Migration and runtime database users must differ");
        }
        Flyway flyway = Flyway.configure()
                .dataSource(runtime.getUrl(), migration.getUsername(), migration.getPassword())
                .locations("classpath:db/replay")
                .load();
        flyway.migrate();
        return flyway;
    }

    @Bean
    @ConditionalOnProperty(prefix = "events.replay", name = "enabled", havingValue = "true")
    JdbcTemplate replayJdbcTemplate(DataSource replayDataSource) {
        return new JdbcTemplate(replayDataSource);
    }

    @Bean
    @ConditionalOnProperty(prefix = "events.replay", name = "enabled", havingValue = "true")
    ReplayAuditRepository replayAuditRepository(JdbcTemplate replayJdbcTemplate, Flyway replayFlyway) {
        Boolean safe = replayJdbcTemplate.queryForObject("SELECT "
                + "has_table_privilege(current_user, 'replay_audit', 'INSERT') AND "
                + "NOT has_table_privilege(current_user, 'replay_audit', 'UPDATE') AND "
                + "NOT has_table_privilege(current_user, 'replay_audit', 'DELETE') AND "
                + "NOT has_table_privilege(current_user, 'replay_audit', 'TRUNCATE') AND "
                + "NOT has_table_privilege(current_user, 'replay_audit', 'TRIGGER') AND "
                + "NOT pg_has_role(current_user, (SELECT relowner FROM pg_class "
                + "WHERE oid = 'replay_audit'::regclass), 'MEMBER')", Boolean.class);
        if (!Boolean.TRUE.equals(safe)) {
            throw new IllegalStateException("Runtime role must only insert replay audit entries and not own the table");
        }
        return new JdbcReplayAuditRepository(replayJdbcTemplate);
    }

    @Bean
    @ConditionalOnProperty(prefix = "events.replay", name = "enabled", havingValue = "true")
    JwtDecoder replayJwtDecoder(ReplayProperties properties) {
        ReplayProperties.Oidc oidc = properties.getOidc();
        requireConfigured(oidc.getIssuerUri(), "events.replay.oidc.issuer-uri");
        requireConfigured(oidc.getAudience(), "events.replay.oidc.audience");
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withIssuerLocation(oidc.getIssuerUri()).build();
        OAuth2TokenValidator<Jwt> withIssuer = JwtValidators.createDefaultWithIssuer(oidc.getIssuerUri());
        OAuth2TokenValidator<Jwt> audience = jwt -> {
            if (jwt.getAudience() != null && jwt.getAudience().contains(oidc.getAudience())) {
                return OAuth2TokenValidatorResult.success();
            }
            return OAuth2TokenValidatorResult.failure(
                    new OAuth2Error("invalid_token", "Required audience is missing", null));
        };
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(List.of(withIssuer, audience)));
        return decoder;
    }

    @Bean
    @ConditionalOnProperty(prefix = "events.replay", name = "enabled", havingValue = "true")
    OidcSupportIdentity oidcSupportIdentity(JwtDecoder replayJwtDecoder, ReplayProperties properties) {
        return new OidcSupportIdentity(replayJwtDecoder, properties.getOidc().getSupportRole());
    }

    @Bean
    @ConditionalOnProperty(prefix = "events.replay", name = "enabled", havingValue = "true")
    ReplayService enabledReplayService(
            ObjectMapper mapper,
            EventSchemaValidator validator,
            OidcSupportIdentity identity,
            ReplayAuditRepository audit) {
        return new ReplayService(mapper, validator, identity, audit, Clock.systemUTC(), true);
    }

    @Bean
    @ConditionalOnProperty(prefix = "events.replay", name = "enabled", havingValue = "true")
    VerificationRepository verificationRepository(JdbcTemplate replayJdbcTemplate, Flyway replayFlyway) {
        return new VerificationRepository(replayJdbcTemplate);
    }

    @Bean
    @ConditionalOnProperty(prefix = "events.replay", name = "enabled", havingValue = "true")
    VerificationReplayService verificationReplayService(ConsumerFactory<String, String> consumers,
            ObjectMapper mapper, OidcSupportIdentity identity,
            @Qualifier("enabledReplayService") ReplayService replay,
            VerificationRepository repository, ReplayAuditRepository audit,
            @Value("${events.replay.verification-group:}") String group) {
        requireConfigured(group, "events.replay.verification-group");
        return new VerificationReplayService(consumers, mapper, identity, replay, repository, audit, group);
    }

    @Bean
    @ConditionalOnMissingBean(ReplayService.class)
    ReplayService disabledReplayService(ObjectMapper mapper, EventSchemaValidator validator) {
        return ReplayService.disabled(mapper, validator);
    }

    private static void requireConfigured(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " must be configured when events.replay.enabled=true");
        }
    }
}
