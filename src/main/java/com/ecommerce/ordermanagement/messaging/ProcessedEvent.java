package com.ecommerce.ordermanagement.messaging;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A consumed event ID, kept so redelivered events are skipped (idempotent consumer). */
@Entity
@Table(name = "processed_events")
public class ProcessedEvent {

    @Id
    @Column(name = "event_id")
    private UUID eventId;

    @Column(name = "event_type", nullable = false, length = 200)
    private String eventType;

    @Column(name = "processed_at", nullable = false)
    private Instant processedAt;

    /** Required by JPA. */
    protected ProcessedEvent() {}

    /** @return the event ID */
    public UUID getEventId() {
        return eventId;
    }

    /** @return the event type */
    public String getEventType() {
        return eventType;
    }

    /** @return when it was handled */
    public Instant getProcessedAt() {
        return processedAt;
    }
}
