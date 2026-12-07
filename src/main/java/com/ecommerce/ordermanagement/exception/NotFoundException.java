package com.ecommerce.ordermanagement.exception;

/** A requested resource does not exist. Mapped to HTTP 404. */
public final class NotFoundException extends BusinessException {

    /**
     * Creates the exception.
     *
     * @param code stable error code
     * @param message description safe to show to clients
     */
    public NotFoundException(String code, String message) {
        super(code, message);
    }
}
