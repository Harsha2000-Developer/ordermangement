package com.ecommerce.ordermanagement.event.incoming;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Events this service consumes, with the rules they must meet. Unknown fields are ignored. */
public final class IncomingEventPayloads {

    /** A product was added. */
    public static final String PRODUCT_CREATED = "com.ecommerce.products.ProductCreated";
    /** A product changed. */
    public static final String PRODUCT_UPDATED = "com.ecommerce.products.ProductUpdated";
    /** A cart changed. */
    public static final String CART_CHANGED = "com.ecommerce.carts.CartChanged";
    /** Inventory holds the order's stock. */
    public static final String STOCK_RESERVED = "com.ecommerce.inventory.StockReserved";
    /** Inventory could not hold the order's stock. */
    public static final String STOCK_REJECTED = "com.ecommerce.inventory.StockRejected";
    /** Inventory took the held stock for good. */
    public static final String RESERVATION_COMMITTED = "com.ecommerce.inventory.ReservationCommitted";
    /** Payments authorized the order total. */
    public static final String PAYMENT_AUTHORIZED = "com.ecommerce.payments.PaymentAuthorized";
    /** Payments declined the order. */
    public static final String PAYMENT_DECLINED = "com.ecommerce.payments.PaymentDeclined";

    private IncomingEventPayloads() {}

    /**
     * Product snapshot.
     *
     * @param productId product ID
     * @param name display name
     * @param price unit price in USD
     * @param active whether it is on sale
     * @param revision snapshot revision
     */
    public record ProductSnapshot(@NotNull UUID productId, @NotBlank @Size(max = 160) String name,
            @NotNull @DecimalMin("0.01") BigDecimal price, @NotNull Boolean active, @NotNull @PositiveOrZero Long revision) {}

    /**
     * Cart snapshot.
     *
     * @param userId the owner
     * @param revision snapshot revision
     * @param items products and quantities
     */
    public record CartChanged(@NotNull UUID userId, @NotNull @PositiveOrZero Long revision,
            @NotNull @Size(max = 100) List<@Valid @NotNull CartItem> items) {}

    /**
     * One cart line.
     *
     * @param productId product ID
     * @param quantity quantity
     */
    public record CartItem(@NotNull UUID productId, @Min(1) @Max(1000) int quantity) {}

    /**
     * A reply that only names the order: StockReserved, ReservationCommitted.
     *
     * @param orderId the order
     */
    public record OrderReply(@NotNull UUID orderId) {}

    /**
     * A refusal with a reason: StockRejected, PaymentDeclined.
     *
     * @param orderId the order
     * @param reason machine-readable reason
     */
    public record Refusal(@NotNull UUID orderId, @NotBlank @Size(max = 60) String reason) {}

    /**
     * Payment authorized.
     *
     * @param orderId the order
     * @param paymentId the payment reference
     * @param amount the authorized amount in USD
     */
    public record PaymentAuthorized(@NotNull UUID orderId, @NotBlank @Size(max = 100) String paymentId,
            @NotNull @DecimalMin("0.01") BigDecimal amount) {}
}
