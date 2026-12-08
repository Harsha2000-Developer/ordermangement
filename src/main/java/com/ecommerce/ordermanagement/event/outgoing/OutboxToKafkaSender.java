package com.ecommerce.ordermanagement.event.outgoing;

import com.ecommerce.ordermanagement.config.AppProperties;
import com.ecommerce.ordermanagement.model.OutboxMessage;
import com.ecommerce.ordermanagement.repository.OutboxRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Publishes outbox messages to Kafka.
 *
 * <p>Each run locks a batch of pending rows, sends them in order and waits for Kafka to
 * acknowledge each one before marking it published. If a send fails the run stops, so later
 * events for the same key are never published ahead of an earlier one; the next run retries.
 * Delivery is therefore at-least-once, and consumers drop duplicates by event ID.
 */
@Component
@Slf4j
public class OutboxToKafkaSender {

    private final OutboxRepository outboxRepository;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate transactions;
    private final AppProperties.Outbox settings;
    private final Clock clock;
    private final Counter published;
    private final Counter failed;

    /**
     * Creates the relay.
     *
     * @param outbox outbox repository
     * @param kafka Kafka producer template
     * @param transactions transaction template
     * @param properties relay settings
     * @param clock clock for publish timestamps
     * @param meters metrics registry
     */
    public OutboxToKafkaSender(OutboxRepository outboxRepository, KafkaTemplate<String, String> kafka,
            TransactionTemplate transactions, AppProperties properties, Clock clock, MeterRegistry meters) {
        this.outboxRepository = outboxRepository;
        this.kafka = kafka;
        this.transactions = transactions;
        this.settings = properties.outbox();
        this.clock = clock;
        this.published = meters.counter("outbox.messages.published");
        this.failed = meters.counter("outbox.messages.failed");
        Gauge.builder("outbox.messages.pending", outboxRepository, OutboxRepository::countByPublishedAtIsNull)
                .register(meters);
    }

    /**
     * Publishes one batch of pending messages.
     *
     * @return number of messages published
     */
    @Scheduled(fixedDelayString = "${app.outbox.poll-interval}")
    public int publishPending() {
        Integer count = transactions.execute(status -> {
            List<OutboxMessage> batch = outboxRepository.lockPending(settings.batchSize());
            int sent = 0;
            for (OutboxMessage message : batch) {
                try {
                    ProducerRecord<String, String> record =
                            new ProducerRecord<>(message.getTopic(), message.getKey(), message.getPayload());
                    record.headers().add("ce_type", message.getType().getBytes(StandardCharsets.UTF_8));
                    kafka.send(record).get(settings.sendTimeout().toMillis(), TimeUnit.MILLISECONDS);
                    message.markPublished(clock.instant());
                    published.increment();
                    sent++;
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    message.recordFailure();
                    break;
                } catch (Exception exception) {
                    message.recordFailure();
                    failed.increment();
                    log.warn("Outbox publish failed for event {} on {} (attempt {}): {}", message.getId(),
                            message.getTopic(), message.getAttempts(), exception.toString());
                    break;
                }
            }
            return sent;
        });
        return count == null ? 0 : count;
    }

    /** Deletes published messages older than the retention period. Runs hourly. */
    @Scheduled(cron = "${app.outbox.cleanup-cron:0 0 * * * *}")
    public void deleteOldMessages() {
        transactions.executeWithoutResult(status -> {
            int deleted = outboxRepository.deletePublishedBefore(clock.instant().minus(settings.retention()));
            if (deleted > 0) {
                log.info("Deleted {} published outbox messages", deleted);
            }
        });
    }
}
