package com.ecommerce.ordermanagement.event.outgoing;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Commands the checkout saga sends, keyed by order ID. Their shapes are owned by the receiving
 * services; see {@code contracts/events} in ecommerce-platform.
 */
public final class CheckoutCommands {

    /** Hold stock for an order, on {@code inventory.commands.v1}. */
    public static final String RESERVE_STOCK = "com.ecommerce.inventory.ReserveStock";
    /** Make the hold permanent, on {@code inventory.commands.v1}. */
    public static final String COMMIT_RESERVATION = "com.ecommerce.inventory.CommitReservation";
    /** Cancel the hold, on {@code inventory.commands.v1}. */
    public static final String RELEASE_RESERVATION = "com.ecommerce.inventory.ReleaseReservation";
    /** Authorize the order's total, on {@code payments.commands.v1}. */
    public static final String AUTHORIZE_PAYMENT = "com.ecommerce.payments.AuthorizePayment";
    /** Cancel the authorization, on {@code payments.commands.v1}. */
    public static final String VOID_PAYMENT = "com.ecommerce.payments.VoidPayment";

    private CheckoutCommands() {}

    /**
     * Hold stock.
     *
     * @param orderId the order
     * @param items products and quantities
     */
    public record ReserveStock(UUID orderId, List<Item> items) {}

    /**
     * One product to hold.
     *
     * @param productId product ID
     * @param quantity quantity
     */
    public record Item(UUID productId, int quantity) {}

    /**
     * Commit or release a reservation, or void a payment.
     *
     * @param orderId the order
     */
    public record OrderCommand(UUID orderId) {}

    /**
     * Authorize a payment.
     *
     * @param orderId the order
     * @param customerId who pays
     * @param amount the order total in USD
     */
    public record AuthorizePayment(UUID orderId, UUID customerId, BigDecimal amount) {}
}
