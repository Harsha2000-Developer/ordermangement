package com.ecommerce.ordermanagement.events;

import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * The JSON envelope every event is wrapped in, modelled on CloudEvents 1.0 attributes.
 *
 * @param id unique event ID; consumers use it to drop duplicates
 * @param type event type, for example {@code com.ecommerce.users.UserRegistered}
 * @param source the publishing service
 * @param subject the aggregate the event is about (also the Kafka message key)
 * @param time when the change happened
 * @param dataVersion schema version of {@code data}; bumped on breaking changes
 * @param data the event payload
 */
public record EventEnvelope(
        UUID id,
        String type,
        String source,
        String subject,
        Instant time,
        int dataVersion,
        JsonNode data) {

    /** Current payload schema version written by this service. */
    public static final int DATA_VERSION = 1;
}
