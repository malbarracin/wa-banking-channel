package com.bcra.events.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bcra.events.verification.repository.VerificationRepository;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class VerificationRepositoryTest {
    @Test
    @DisplayName("Deduplica por grupo y revierte el efecto y su clave juntos")
    void deduplicatesPerGroupAndRollsBackEffect() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:verification-repository;DB_CLOSE_DELAY=-1");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE TABLE verification_effect (sequence_id BIGINT GENERATED ALWAYS AS IDENTITY, "
                + "consumer_group VARCHAR(100) NOT NULL, event_id VARCHAR(36) NOT NULL, "
                + "conversation_id VARCHAR(200) NOT NULL, UNIQUE (consumer_group, event_id))");
        VerificationRepository repository = new VerificationRepository(jdbc);
        repository.apply("one", "event", "conversation");
        repository.apply("one", "event", "conversation");
        repository.apply("two", "event", "conversation");
        assertThat(repository.events("one")).containsExactly("event");
        assertThat(repository.events("two")).containsExactly("event");
        TransactionTemplate transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            repository.apply("one", "rolled-back", "conversation");
            throw new IllegalStateException("rollback");
        })).isInstanceOf(IllegalStateException.class);
        repository.apply("one", "rolled-back", "conversation");
        assertThat(repository.events("one")).containsExactly("event", "rolled-back");
    }
}
