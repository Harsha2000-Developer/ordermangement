package com.ecommerce.ordermanagement.model;

/** The checkout saga's current step. Internal: the API shows {@link OrderStatus} only. */
public enum CheckoutStep {
    /** {@code ReserveStock} sent; waiting for inventory. */
    RESERVING_STOCK,
    /** Stock held, {@code AuthorizePayment} sent; waiting for payments. */
    AUTHORIZING_PAYMENT,
    /** Payment authorized, {@code CommitReservation} sent; waiting for inventory. */
    COMMITTING_STOCK,
    /** Nothing more to wait for. */
    DONE
}
