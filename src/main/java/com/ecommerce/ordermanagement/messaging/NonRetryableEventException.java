package com.ecommerce.ordermanagement.messaging;

/**
 * A message that will fail however often it is retried, such as invalid JSON or a command that is
 * not allowed in the current state. It goes straight to the dead-letter topic.
 */
public class NonRetryableEventException extends RuntimeException {

    /**
     * Creates the exception.
     *
     * @param message what is wrong with the message
     */
    public NonRetryableEventException(String message) {
        super(message);
    }

    /**
     * Creates the exception.
     *
     * @param message what is wrong with the message
     * @param cause the parsing or validation failure
     */
    public NonRetryableEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
