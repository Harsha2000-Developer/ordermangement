package com.ecommerce.ordermanagement.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Application settings under the {@code app} prefix.
 *
 * <p>Bound once at startup and validated, so a missing or invalid value stops the service from
 * starting instead of failing later at runtime.
 *
 * @param kafka messaging settings
 * @param outbox transactional outbox relay settings
 * @param consumer retry settings for consumed messages
 * @param checkout checkout saga settings
 */
@Validated
@ConfigurationProperties("app")
public record AppProperties(@Valid @NotNull Kafka kafka, @Valid @NotNull Outbox outbox,
        @Valid @NotNull Consumer consumer, @Valid @NotNull Checkout checkout) {

    /**
     * Kafka settings owned by this application (connection settings live under {@code spring.kafka}).
     *
     * @param source CloudEvents {@code source} attribute written on every published event
     * @param createTopics whether the service creates its topics on startup (local and test only;
     *     Terraform owns topics in cloud environments)
     * @param partitions partition count used when creating topics
     * @param replicationFactor replication factor used when creating topics
     */
    public record Kafka(
            @NotBlank String source,
            boolean createTopics,
            @Min(1) @Max(64) int partitions,
            @Min(1) @Max(5) short replicationFactor) {}

    /**
     * Outbox relay settings.
     *
     * @param pollInterval delay between relay runs
     * @param batchSize maximum messages published per run
     * @param sendTimeout how long to wait for a Kafka acknowledgement per message
     * @param retention how long published messages are kept before cleanup
     */
    public record Outbox(
            @NotNull Duration pollInterval,
            @Min(1) @Max(1000) int batchSize,
            @NotNull Duration sendTimeout,
            @NotNull Duration retention) {}

    /**
     * How failed messages are retried before they go to the dead-letter topic.
     *
     * @param maxRetries retries after the first attempt
     * @param initialBackoff delay before the first retry
     * @param maxBackoff longest delay between retries; delays double up to this
     */
    public record Consumer(
            @Min(0) @Max(20) int maxRetries,
            @NotNull Duration initialBackoff,
            @NotNull Duration maxBackoff) {}

    /**
     * Checkout saga settings.
     *
     * @param timeout how long an order may wait for stock and payment before it is cancelled
     * @param sweepInterval how often overdue orders are looked for
     * @param sweepBatchSize most overdue orders cancelled per sweep
     */
    public record Checkout(
            @NotNull Duration timeout,
            @NotNull Duration sweepInterval,
            @Min(1) @Max(1000) int sweepBatchSize) {}
}
