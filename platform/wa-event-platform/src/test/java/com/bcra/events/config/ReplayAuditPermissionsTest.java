package com.bcra.events.config;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bcra.events.messaging.dto.ReplayAuditEntry;
import java.time.Instant;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
class ReplayAuditPermissionsTest {
    @Container
    static final GenericContainer<?> DATABASE = new GenericContainer<>("postgres:16-alpine")
            .withEnv("POSTGRES_PASSWORD", "test-password")
            .withExposedPorts(5432);

    @Test
    @DisplayName("El rol de ejecución inserta auditoría y no puede actualizar ni borrar")
    void runtimeRoleCanInsertButCannotChangeAudit() {
        String url = "jdbc:postgresql://" + DATABASE.getHost() + ":" + DATABASE.getMappedPort(5432) + "/postgres";
        Flyway flyway = Flyway.configure().dataSource(url, "postgres", "test-password")
                .locations("classpath:db/replay").load();
        flyway.migrate();
        JdbcTemplate owner = new JdbcTemplate(new DriverManagerDataSource(url, "postgres", "test-password"));
        owner.execute("CREATE ROLE replay_runtime LOGIN PASSWORD 'runtime-password'");
        owner.execute("GRANT INSERT ON replay_audit TO replay_runtime");
        owner.execute("GRANT USAGE ON SEQUENCE replay_audit_id_seq TO replay_runtime");
        JdbcTemplate runtime = new JdbcTemplate(new DriverManagerDataSource(url, "replay_runtime", "runtime-password"));
        var audit = new ReplayConfiguration().replayAuditRepository(runtime, flyway);
        audit.append(new ReplayAuditEntry(Instant.now(), "support", "source", 0, 1, null, null, null,
                "INC-1", "STARTED"));
        assertThatThrownBy(() -> runtime.update("UPDATE replay_audit SET result = 'CHANGED'"))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> runtime.update("DELETE FROM replay_audit"))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        owner.execute("GRANT UPDATE ON replay_audit TO replay_runtime");
        assertThatThrownBy(() -> new ReplayConfiguration().replayAuditRepository(runtime, flyway))
                .isInstanceOf(IllegalStateException.class);
    }
}
