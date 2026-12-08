package com.ecommerce.ordermanagement.event.incoming;

import com.ecommerce.ordermanagement.repository.ProcessedEventRepository;
import java.time.Clock;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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
@RequiredArgsConstructor
@Slf4j
public class DuplicateEventFilter {

    private static final Duration RETENTION = Duration.ofDays(14);

    private final ProcessedEventRepository processedEventRepository;
    private final Clock clock;

    /**
     * Records the event and says whether it should be handled.
     *
     * @param event the received event
     * @return {@code true} the first time, {@code false} for a duplicate
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean firstDelivery(IncomingEvent event) {
        boolean first = processedEventRepository.insertIfAbsent(event.id(), event.type(), clock.instant()) == 1;
        if (!first) {
            log.debug("Skipping duplicate event {} ({})", event.id(), event.type());
        }
        return first;
    }

    /** Deletes processed IDs older than two Kafka retention periods, once an hour. */
    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT5M")
    @Transactional
    public void deleteOldEntries() {
        processedEventRepository.deleteProcessedBefore(clock.instant().minus(RETENTION));
    }
}
