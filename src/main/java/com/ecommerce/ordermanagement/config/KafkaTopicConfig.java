package com.ecommerce.ordermanagement.config;

import com.ecommerce.ordermanagement.events.Topics;
import java.util.ArrayList;
import java.util.List;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;

/**
 * Creates the topics this service uses on startup when {@code app.kafka.create-topics} is true.
 *
 * <p>Local development and tests only, where it also creates consumed topics so the service can
 * start before their producers. In AWS, Terraform owns every topic.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty("app.kafka.create-topics")
public class KafkaTopicConfig {

    /**
     * Published, consumed and dead-letter topics.
     *
     * @param properties application settings
     * @param service this service's name
     * @return the topic definitions
     */
    @Bean
    KafkaAdmin.NewTopics orderTopics(AppProperties properties, @Value("${spring.application.name}") String service) {
        int partitions = properties.kafka().partitions();
        short replicas = properties.kafka().replicationFactor();
        List<NewTopic> topics = new ArrayList<>();
        for (String published : List.of(Topics.ORDERS, Topics.INVENTORY_COMMANDS, Topics.PAYMENT_COMMANDS)) {
            topics.add(topic(published, partitions, replicas));
        }
        for (String consumed : List.of(Topics.CARTS, Topics.PRODUCTS, Topics.INVENTORY, Topics.PAYMENTS)) {
            topics.add(topic(consumed, partitions, replicas));
            topics.add(topic(Topics.deadLetter(consumed, service), 1, replicas));
        }
        return new KafkaAdmin.NewTopics(topics.toArray(NewTopic[]::new));
    }

    private static NewTopic topic(String name, int partitions, short replicas) {
        return TopicBuilder.name(name).partitions(partitions).replicas(replicas).build();
    }
}
