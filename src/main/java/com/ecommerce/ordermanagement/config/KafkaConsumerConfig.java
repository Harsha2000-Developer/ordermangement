package com.ecommerce.ordermanagement.config;

import com.ecommerce.ordermanagement.events.Topics;
import com.ecommerce.ordermanagement.messaging.NonRetryableEventException;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;

/**
 * Error handling for every Kafka listener.
 *
 * <p>A failing message is retried with exponential backoff (a database outage or lock timeout
 * usually clears). After the last retry, or at once for messages that can never succeed (bad JSON,
 * invalid payload, impossible state change), it is copied to {@code <topic>.<service>.dlt} with the
 * failure in its headers and the partition moves on. Spring Boot attaches this handler to the
 * default listener container factory.
 */
@Configuration(proxyBeanMethods = false)
public class KafkaConsumerConfig {

    /**
     * The error handler used by all listeners.
     *
     * @param template publishes to the dead-letter topics
     * @param properties retry settings
     * @param service this service's name, part of each dead-letter topic name
     * @return the error handler
     */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> template, AppProperties properties,
            @Value("${spring.application.name}") String service) {
        var recoverer = new DeadLetterPublishingRecoverer(template,
                (record, exception) -> new TopicPartition(Topics.deadLetter(record.topic(), service), -1));
        var backOff = new ExponentialBackOffWithMaxRetries(properties.consumer().maxRetries());
        backOff.setInitialInterval(properties.consumer().initialBackoff().toMillis());
        backOff.setMultiplier(2.0);
        backOff.setMaxInterval(properties.consumer().maxBackoff().toMillis());
        var handler = new DefaultErrorHandler(recoverer, backOff);
        handler.addNotRetryableExceptions(NonRetryableEventException.class);
        return handler;
    }
}
