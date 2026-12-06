package com.ecommerce.ordermanagement.messaging;

import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Makes event handling idempotent.
 *
 * <p>Kafka delivers at least once. The event ID is inserted into {@code processed_events} in the
 * same transaction as the handler's changes, so an event is either fully applied and recorded, or
 * neither, and a redelivery is skipped.
 */
@Component
public class Inbox {

    private static final Logger log = LoggerFactory.getLogger(Inbox.class);
    private static final Duration RETENTION = Duration.ofDays(14);

    private final ProcessedEventRepository processed;
    private final Clock clock;

    /**
     * Creates the inbox.
     *
     * @param processed storage for handled event IDs
     * @param clock clock
     */
    public Inbox(ProcessedEventRepository processed, Clock clock) {
        this.processed = processed;
        this.clock = clock;
    }

    /**
     * Records the event and says whether it should be handled.
     *
     * @param event the received event
     * @return {@code true} the first time, {@code false} for a duplicate
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean firstDelivery(IncomingEvent event) {
        boolean first = processed.insertIfAbsent(event.id(), event.type(), clock.instant()) == 1;
        if (!first) {
            log.debug("Skipping duplicate event {} ({})", event.id(), event.type());
        }
        return first;
    }

    /** Deletes processed IDs older than two Kafka retention periods, once an hour. */
    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT5M")
    @Transactional
    public void deleteOldEntries() {
        processed.deleteProcessedBefore(clock.instant().minus(RETENTION));
    }
}
