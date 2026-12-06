package com.ecommerce.ordermanagement.events;

import com.ecommerce.ordermanagement.config.AppProperties;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Records events in the outbox table as part of the caller's database transaction.
 *
 * <p>The transaction is mandatory: an event written outside one could be published for a change
 * that never commits.
 */
@Component
public class OutboxWriter {

    private final OutboxRepository outbox;
    private final JsonMapper json;
    private final Clock clock;
    private final String source;

    /**
     * Creates the writer.
     *
     * @param outbox outbox repository
     * @param json JSON mapper
     * @param clock clock for event timestamps
     * @param properties supplies the event source name
     */
    public OutboxWriter(OutboxRepository outbox, JsonMapper json, Clock clock, AppProperties properties) {
        this.outbox = outbox;
        this.json = json;
        this.clock = clock;
        this.source = properties.kafka().source();
    }

    /**
     * Adds an event to the outbox.
     *
     * @param topic destination topic
     * @param key message key; events with the same key are delivered in order
     * @param type event type
     * @param data event payload
     * @return the event ID
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID append(String topic, String key, String type, Object data) {
        UUID id = UUID.randomUUID();
        Instant now = clock.instant();
        EventEnvelope envelope = new EventEnvelope(id, type, source, key, now,
                EventEnvelope.DATA_VERSION, json.valueToTree(data));
        outbox.save(new OutboxMessage(id, topic, key, type, json.writeValueAsString(envelope), now));
        return id;
    }
}
