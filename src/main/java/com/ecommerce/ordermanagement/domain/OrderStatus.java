package com.ecommerce.ordermanagement.domain;

/** Where an order stands, as customers see it. Every status except {@link #PENDING} is final. */
public enum OrderStatus {
    /** Checkout is in progress: stock and payment are being arranged. */
    PENDING,
    /** Paid; stock is taken and the cart is emptied. */
    CONFIRMED,
    /** At least one product was out of stock or no longer on sale. Nothing was charged. */
    OUT_OF_STOCK,
    /** The payment was declined. Held stock was released. */
    PAYMENT_DECLINED,
    /** Checkout did not finish in time or a service answered unexpectedly. Everything was undone. */
    FAILED;

    /** @return whether the status can no longer change */
    public boolean isFinal() {
        return this != PENDING;
    }
}
