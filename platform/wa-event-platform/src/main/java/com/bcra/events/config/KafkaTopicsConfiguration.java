package com.bcra.events.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;

@Configuration(proxyBeanMethods = false)
public class KafkaTopicsConfiguration {

    @Bean
    KafkaAdmin.NewTopics channelTopics(
            @Value("${events.topics.partitions:3}") int partitions,
            @Value("${events.topics.replication-factor:1}") int replicationFactor,
            @Value("${events.topics.operational-retention-ms:604800000}") long operationalRetention,
            @Value("${events.topics.dlq-retention-ms:2592000000}") long dlqRetention) {
        return new KafkaAdmin.NewTopics(
                topic("wa.message.received.v1", partitions, replicationFactor, operationalRetention),
                topic("wa.message.ready-to-send.v1", partitions, replicationFactor, operationalRetention),
                topic("wa.message.status.v1", partitions, replicationFactor, operationalRetention),
                topic("wa.message.dlq.v1", partitions, replicationFactor, dlqRetention));
    }

    private NewTopic topic(String name, int partitions, int replicationFactor, long retention) {
        return TopicBuilder.name(name)
                .partitions(partitions)
                .replicas(replicationFactor)
                .config(TopicConfig.CLEANUP_POLICY_CONFIG, TopicConfig.CLEANUP_POLICY_DELETE)
                .config(TopicConfig.RETENTION_MS_CONFIG, Long.toString(retention))
                .build();
    }
}
