package com.ecommerce.ordermanagement.event.outgoing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ecommerce.ordermanagement.config.AppProperties;
import com.ecommerce.ordermanagement.event.KafkaTopics;
import com.ecommerce.ordermanagement.model.OutboxMessage;
import com.ecommerce.ordermanagement.repository.OutboxRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class OutboxTest {

    private static final Instant NOW = Instant.parse("2026-12-05T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final AppProperties PROPERTIES = new AppProperties(
            new AppProperties.Kafka("/ecommerce/ordermanagement", false, 1, (short) 1),
            new AppProperties.Outbox(Duration.ofMillis(100), 10, Duration.ofSeconds(1), Duration.ofDays(7)),
            new AppProperties.Consumer(1, Duration.ofMillis(100), Duration.ofMillis(200)),
            new AppProperties.Checkout(Duration.ofMinutes(2), Duration.ofSeconds(15), 100));

    private final OutboxRepository outboxRepository = mock(OutboxRepository.class);
    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final JsonMapper json = JsonMapper.builder().findAndAddModules().build();

    @Test
    void writerWrapsPayloadInEnvelope() {
        EventPublisher eventPublisher = new EventPublisher(outboxRepository, json, CLOCK, PROPERTIES);
        UUID userId = UUID.randomUUID();

        UUID eventId = eventPublisher.publish(KafkaTopics.ORDERS, userId.toString(), OrderEvents.FAILED,
                new OrderEvents.OrderFailed(userId, userId, "FAILED", "CHECKOUT_TIMEOUT"));

        ArgumentCaptor<OutboxMessage> saved = ArgumentCaptor.forClass(OutboxMessage.class);
        verify(outboxRepository).save(saved.capture());
        OutboxMessage message = saved.getValue();
        assertThat(message.getId()).isEqualTo(eventId);
        assertThat(message.getTopic()).isEqualTo("orders.v1");
        assertThat(message.getKey()).isEqualTo(userId.toString());
        JsonNode envelope = json.readTree(message.getPayload());
        assertThat(envelope.get("type").asString()).isEqualTo(OrderEvents.FAILED);
        assertThat(envelope.get("source").asString()).isEqualTo("/ecommerce/ordermanagement");
        assertThat(envelope.get("subject").asString()).isEqualTo(userId.toString());
        assertThat(envelope.get("dataVersion").asInt()).isEqualTo(1);
        assertThat(envelope.get("data").get("reason").asString()).isEqualTo("CHECKOUT_TIMEOUT");
    }

    @Test
    void relayPublishesInOrderAndMarksMessages() {
        OutboxMessage first = message();
        OutboxMessage second = message();
        when(outboxRepository.lockPending(anyInt())).thenReturn(List.of(first, second));
        when(kafka.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));

        int sent = relay().publishPending();

        assertThat(sent).isEqualTo(2);
        assertThat(first.getPublishedAt()).isEqualTo(NOW);
        assertThat(second.getPublishedAt()).isEqualTo(NOW);
    }

    @Test
    void relayStopsAtFirstFailureToKeepOrder() {
        OutboxMessage first = message();
        OutboxMessage second = message();
        when(outboxRepository.lockPending(anyInt())).thenReturn(List.of(first, second));
        when(kafka.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker down")));

        int sent = relay().publishPending();

        assertThat(sent).isZero();
        assertThat(first.getPublishedAt()).isNull();
        assertThat(first.getAttempts()).isEqualTo(1);
        assertThat(second.getAttempts()).isZero();
        verify(kafka).send(any(ProducerRecord.class));
    }

    @Test
    void cleanupDeletesMessagesOlderThanRetention() {
        relay().deleteOldMessages();

        verify(outboxRepository).deletePublishedBefore(NOW.minus(Duration.ofDays(7)));
        verify(outboxRepository, never()).lockPending(anyInt());
    }

    private OutboxToKafkaSender relay() {
        PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        return new OutboxToKafkaSender(outboxRepository, kafka, new TransactionTemplate(transactions), PROPERTIES, CLOCK,
                new SimpleMeterRegistry());
    }

    private static OutboxMessage message() {
        UUID id = UUID.randomUUID();
        return new OutboxMessage(id, KafkaTopics.ORDERS, id.toString(), OrderEvents.FAILED, "{}", NOW);
    }
}
