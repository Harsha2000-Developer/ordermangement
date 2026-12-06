package com.ecommerce.ordermanagement.messaging;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads event envelopes and payloads from Kafka message values.
 *
 * <p>Unknown fields are ignored so producers can add optional fields without breaking this
 * consumer. Payloads are validated with Bean Validation; anything malformed is reported as
 * {@link NonRetryableEventException} so it goes to the dead-letter topic instead of blocking the
 * partition.
 */
@Component
public class EventParser {

    private final JsonMapper json;
    private final Validator validator;

    /**
     * Creates the parser.
     *
     * @param json the application's JSON mapper, relaxed here for unknown fields
     * @param validator Bean Validation validator
     */
    public EventParser(JsonMapper json, Validator validator) {
        // Ignore unknown fields (compatible schema evolution); read decimals exactly (money).
        this.json = json.rebuild()
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .build();
        this.validator = validator;
    }

    /**
     * Parses the envelope.
     *
     * @param value Kafka message value
     * @return the envelope
     * @throws NonRetryableEventException if it is not a valid envelope
     */
    public IncomingEvent envelope(String value) {
        try {
            JsonNode root = json.readTree(value);
            JsonNode id = root.path("id");
            JsonNode type = root.path("type");
            JsonNode data = root.path("data");
            if (!id.isString() || !type.isString() || !data.isObject()) {
                throw new NonRetryableEventException("Envelope needs string id and type and an object data");
            }
            return new IncomingEvent(UUID.fromString(id.asString()), type.asString(),
                    root.path("subject").asString(null), data);
        } catch (JacksonException | IllegalArgumentException exception) {
            throw new NonRetryableEventException("Message is not a valid event envelope", exception);
        }
    }

    /**
     * Converts and validates a payload.
     *
     * @param event the envelope
     * @param type payload record type
     * @param <T> payload type
     * @return the payload
     * @throws NonRetryableEventException if the payload does not match the type or is invalid
     */
    public <T> T data(IncomingEvent event, Class<T> type) {
        T payload;
        try {
            payload = json.treeToValue(event.data(), type);
        } catch (JacksonException | IllegalArgumentException exception) {
            throw new NonRetryableEventException("Payload of " + event.type() + " does not match its schema",
                    exception);
        }
        Set<ConstraintViolation<T>> violations = validator.validate(payload);
        if (!violations.isEmpty()) {
            throw new NonRetryableEventException("Invalid " + event.type() + ": " + violations.stream()
                    .map(violation -> violation.getPropertyPath() + " " + violation.getMessage())
                    .sorted().collect(Collectors.joining(", ")));
        }
        return payload;
    }
}
