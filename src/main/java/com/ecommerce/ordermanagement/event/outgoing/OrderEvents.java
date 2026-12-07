package com.ecommerce.ordermanagement.event.outgoing;

import com.ecommerce.ordermanagement.model.Order;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Order outcomes published on {@code orders.v1}, keyed by order ID. */
public final class OrderEvents {

    /** The order is paid and its stock taken. */
    public static final String CONFIRMED = "com.ecommerce.orders.OrderConfirmed";
    /** The order ended without a sale. */
    public static final String FAILED = "com.ecommerce.orders.OrderFailed";

    private OrderEvents() {}

    /**
     * Builds the confirmation of an order.
     *
     * @param order a confirmed order
     * @return the payload
     */
    public static OrderConfirmed confirmed(Order order) {
        return new OrderConfirmed(order.getId(), order.getCustomerId(), order.getCartRevision(), order.getTotal(),
                order.getLines().entrySet().stream()
                        .map(line -> new Line(line.getKey(), line.getValue().quantity(), line.getValue().unitPrice()))
                        .toList());
    }

    /**
     * Builds the failure notice of an order.
     *
     * @param order a failed order
     * @return the payload
     */
    public static OrderFailed failed(Order order) {
        return new OrderFailed(order.getId(), order.getCustomerId(), order.getStatus().name(), order.getFailureReason());
    }

    /**
     * An order was confirmed.
     *
     * @param orderId the order
     * @param customerId the buyer
     * @param cartRevision the cart revision bought; the cart service empties that revision
     * @param total amount paid in USD
     * @param items what was bought
     */
    public record OrderConfirmed(UUID orderId, UUID customerId, long cartRevision, BigDecimal total, List<Line> items) {}

    /**
     * One bought product.
     *
     * @param productId product ID
     * @param quantity quantity
     * @param unitPrice unit price in USD
     */
    public record Line(UUID productId, int quantity, BigDecimal unitPrice) {}

    /**
     * An order failed.
     *
     * @param orderId the order
     * @param customerId the buyer
     * @param status {@code OUT_OF_STOCK}, {@code PAYMENT_DECLINED} or {@code FAILED}
     * @param reason machine-readable detail
     */
    public record OrderFailed(UUID orderId, UUID customerId, String status, String reason) {}
}
