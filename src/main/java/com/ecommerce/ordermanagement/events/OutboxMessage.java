package com.ecommerce.ordermanagement.events;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** An event waiting in the outbox table to be published to Kafka. */
@Entity
@Table(name = "outbox_messages")
public class OutboxMessage {

    @Id
    private UUID id;

    @Column(nullable = false, length = 200)
    private String topic;

    @Column(name = "message_key", nullable = false, length = 200)
    private String key;

    @Column(name = "event_type", nullable = false, length = 200)
    private String type;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private String payload;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(nullable = false)
    private int attempts;

    /** Required by JPA. */
    protected OutboxMessage() {}

    /**
     * Creates an unpublished message.
     *
     * @param id event ID (same as the envelope ID)
     * @param topic destination topic
     * @param key Kafka message key
     * @param type event type
     * @param payload serialized envelope
     * @param createdAt when the event was recorded
     */
    public OutboxMessage(UUID id, String topic, String key, String type, String payload, Instant createdAt) {
        this.id = id;
        this.topic = topic;
        this.key = key;
        this.type = type;
        this.payload = payload;
        this.createdAt = createdAt;
    }

    /**
     * Marks the message as delivered to Kafka.
     *
     * @param when delivery time
     */
    public void markPublished(Instant when) {
        publishedAt = when;
    }

    /** Records a failed delivery attempt. */
    public void recordFailure() {
        attempts++;
    }

    /** @return the event ID */
    public UUID getId() {
        return id;
    }

    /** @return the destination topic */
    public String getTopic() {
        return topic;
    }

    /** @return the Kafka message key */
    public String getKey() {
        return key;
    }

    /** @return the event type */
    public String getType() {
        return type;
    }

    /** @return the serialized envelope */
    public String getPayload() {
        return payload;
    }

    /** @return when the event was recorded */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /** @return when it was delivered, or null if pending */
    public Instant getPublishedAt() {
        return publishedAt;
    }

    /** @return number of failed delivery attempts */
    public int getAttempts() {
        return attempts;
    }
}
