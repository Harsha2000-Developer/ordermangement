package com.ecommerce.ordermanagement.event.incoming;

/**
 * A message that will fail however often it is retried, such as invalid JSON or a command that is
 * not allowed in the current state. It goes straight to the dead-letter topic.
 */
public class BadEventException extends RuntimeException {

    /**
     * Creates the exception.
     *
     * @param message what is wrong with the message
     */
    public BadEventException(String message) {
        super(message);
    }

    /**
     * Creates the exception.
     *
     * @param message what is wrong with the message
     * @param cause the parsing or validation failure
     */
    public BadEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
