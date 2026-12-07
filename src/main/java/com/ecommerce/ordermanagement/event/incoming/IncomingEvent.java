package com.ecommerce.ordermanagement.event.incoming;

import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * A received envelope before its payload is converted.
 *
 * @param id event ID, used to drop duplicates
 * @param type event type
 * @param subject aggregate ID
 * @param data raw payload
 */
public record IncomingEvent(UUID id, String type, String subject, JsonNode data) {}
