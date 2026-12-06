package com.ecommerce.ordermanagement.api;

import com.ecommerce.ordermanagement.domain.Order;
import com.ecommerce.ordermanagement.domain.OrderStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * An order as returned by the API.
 *
 * @param id order ID
 * @param customerId the buyer
 * @param status {@code PENDING} while checkout runs, then {@code CONFIRMED}, {@code OUT_OF_STOCK},
 *     {@code PAYMENT_DECLINED} or {@code FAILED}
 * @param failureReason why it failed, such as {@code OUT_OF_STOCK} or {@code LIMIT_EXCEEDED}
 * @param items what was ordered, at checkout prices
 * @param total amount in {@code currency}
 * @param currency always {@code USD}
 * @param cartRevision the cart revision bought
 * @param createdAt when it was placed
 * @param updatedAt last status change
 */
@Schema(name = "Order")
public record OrderResponse(UUID id, UUID customerId, OrderStatus status, String failureReason, List<Line> items,
        BigDecimal total, String currency, long cartRevision, Instant createdAt, Instant updatedAt) {

    /**
     * Maps an order.
     *
     * @param order the order
     * @return the response body
     */
    public static OrderResponse from(Order order) {
        List<Line> lines = order.getLines().entrySet().stream()
                .map(entry -> new Line(entry.getKey(), entry.getValue().name(), entry.getValue().quantity(),
                        entry.getValue().unitPrice(), entry.getValue().lineTotal()))
                .toList();
        return new OrderResponse(order.getId(), order.getCustomerId(), order.getStatus(), order.getFailureReason(),
                lines, order.getTotal(), Order.CURRENCY, order.getCartRevision(), order.getCreatedAt(),
                order.getUpdatedAt());
    }

    /**
     * One order line.
     *
     * @param productId product ID
     * @param name product name at checkout
     * @param quantity quantity
     * @param unitPrice unit price at checkout
     * @param lineTotal unit price times quantity
     */
    @Schema(name = "OrderLine")
    public record Line(UUID productId, String name, int quantity, BigDecimal unitPrice, BigDecimal lineTotal) {}
}
