package com.ecommerce.ordermanagement.exception;

/**
 * Base type for business rule failures.
 *
 * <p>The hierarchy is sealed so the API error handler can map every kind of failure to an HTTP
 * status with an exhaustive {@code switch}; adding a new kind forces that mapping to be updated.
 */
public abstract sealed class BusinessException extends RuntimeException
        permits NotFoundException, ConflictException {

    private final String code;

    /**
     * Creates the exception.
     *
     * @param code stable, machine-readable error code returned to clients
     * @param message human-readable description, safe to show to clients
     */
    protected BusinessException(String code, String message) {
        super(message);
        this.code = code;
    }

    /**
     * * Returns the stable error code, for example {@code ORDER_NOT_FOUND}.
     *
     * @return the error code
     */
    public String code() {
        return code;
    }
}
