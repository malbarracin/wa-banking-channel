package com.bcra.events.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.FileSystemResource;

class KafkaSecurityConfigurationTest {

    @Test
    @DisplayName("El perfil compartido exige TLS, SASL y credenciales externas")
    void sharedProfileRequiresExternalCredentialsAndTls() {
        Properties properties = yaml("src/main/resources/application-shared.yml");

        assertThat(properties).containsEntry("spring.kafka.properties.security.protocol", "SASL_SSL")
                .containsEntry("spring.kafka.properties.sasl.mechanism", "SCRAM-SHA-512")
                .containsEntry("spring.kafka.properties.ssl.endpoint.identification.algorithm", "https")
                .containsEntry("spring.kafka.bootstrap-servers", "${KAFKA_BOOTSTRAP_SERVERS}")
                .containsEntry("spring.kafka.properties.sasl.jaas.config", "${KAFKA_SASL_JAAS_CONFIG}")
                .containsEntry("spring.kafka.properties.ssl.truststore.location", "${KAFKA_SSL_TRUSTSTORE_LOCATION}")
                .containsEntry("spring.kafka.properties.ssl.truststore.password", "${KAFKA_SSL_TRUSTSTORE_PASSWORD}");
    }

    @Test
    @DisplayName("El perfil local no configura TLS ni SASL")
    void localProfileDoesNotEnableTlsOrSasl() {
        Properties properties = yaml("src/main/resources/application.yml");

        assertThat(properties).containsEntry("spring.kafka.bootstrap-servers", "${KAFKA_BOOTSTRAP_SERVERS:localhost:9092}")
                .doesNotContainKeys("spring.kafka.properties.security.protocol", "spring.kafka.properties.sasl.jaas.config");
    }

    @Test
    @DisplayName("El autorizador compartido deniega accesos sin ACL y no crea topics automáticamente")
    void sharedBrokerDeniesAccessWithoutAcl() throws IOException {
        Properties properties = new Properties();
        try (var reader = Files.newBufferedReader(Path.of("config/kafka-shared.properties"))) {
            properties.load(reader);
        }

        assertThat(properties).containsEntry("authorizer.class.name", "org.apache.kafka.metadata.authorizer.StandardAuthorizer")
                .containsEntry("allow.everyone.if.no.acl.found", "false")
                .containsEntry("auto.create.topics.enable", "false");
    }

    @Test
    @DisplayName("Los tres listeners compartidos usan SASL sobre TLS y secretos externos")
    void sharedNodeSecuresEveryListener() throws IOException {
        Properties properties = new Properties();
        try (var reader = Files.newBufferedReader(Path.of("config/kafka-shared.properties"))) {
            properties.load(reader);
        }

        assertThat(properties)
                .containsEntry("listener.security.protocol.map", "CLIENT:SASL_SSL,INTERNAL:SASL_SSL,CONTROLLER:SASL_SSL")
                .containsEntry("inter.broker.listener.name", "INTERNAL")
                .containsEntry("controller.listener.names", "CONTROLLER")
                .containsEntry("sasl.enabled.mechanisms", "SCRAM-SHA-512")
                .containsEntry("sasl.mechanism.inter.broker.protocol", "SCRAM-SHA-512")
                .containsEntry("sasl.mechanism.controller.protocol", "SCRAM-SHA-512")
                .containsEntry("ssl.endpoint.identification.algorithm", "https")
                .containsEntry("ssl.keystore.password", "${KAFKA_SSL_KEYSTORE_PASSWORD}")
                .containsEntry("ssl.truststore.password", "${KAFKA_SSL_TRUSTSTORE_PASSWORD}")
                .containsEntry("listener.name.client.scram-sha-512.sasl.jaas.config", "${KAFKA_CLIENT_LISTENER_JAAS}")
                .containsEntry("listener.name.internal.scram-sha-512.sasl.jaas.config", "${KAFKA_INTERNAL_LISTENER_JAAS}")
                .containsEntry("listener.name.controller.scram-sha-512.sasl.jaas.config", "${KAFKA_CONTROLLER_LISTENER_JAAS}");
    }

    @Test
    @DisplayName("El puerto local de Kafka se publica solo en loopback")
    void localBrokerBindsOnlyToLoopback() {
        Properties properties = yaml("compose.kafka.yml");

        assertThat(properties).containsEntry("services.kafka.ports[0]", "127.0.0.1:${KAFKA_HOST_PORT:-9092}:9092");
    }

    private Properties yaml(String path) {
        YamlPropertiesFactoryBean factory = new YamlPropertiesFactoryBean();
        factory.setResources(new FileSystemResource(path));
        return factory.getObject();
    }
}
