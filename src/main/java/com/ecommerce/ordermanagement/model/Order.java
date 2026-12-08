package com.ecommerce.ordermanagement.model;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * An order and the state of its checkout saga.
 *
 * <p>The client chooses the order ID, so repeating a checkout request after a lost response is
 * safe. Lines keep the name and price at checkout; later catalog changes do not alter the order.
 * {@code status} is what the customer sees; {@code step} tracks which reply the saga waits for.
 */
@Entity
@Table(name = "orders")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Order {

    /** Currency of every amount. */
    public static final String CURRENCY = "USD";

    @Id
    @Getter
    private UUID id;

    @Column(name = "customer_id", nullable = false)
    @Getter
    private UUID customerId;

    @Column(name = "cart_revision", nullable = false)
    @Getter
    private long cartRevision;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "order_lines", joinColumns = @JoinColumn(name = "order_id"))
    @MapKeyColumn(name = "product_id")
    private Map<UUID, OrderLine> lines = new TreeMap<>();

    @Column(nullable = false, precision = 14, scale = 2)
    @Getter
    private BigDecimal total;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Getter
    private OrderStatus status;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    @Getter
    private CheckoutStep step;

    @Column(name = "failure_reason", length = 60)
    @Getter
    private String failureReason;

    @Column(name = "payment_id", length = 100)
    @Getter
    private String paymentId;

    @Column(name = "created_at", nullable = false, updatable = false)
    @Getter
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    @Getter
    private Instant updatedAt;

    /** When the saga gives up if it is still waiting for stock or payment. */
    @Column
    @Getter
    private Instant deadline;

    /** {@code null} until stored, which lets Spring Data persist (not merge) a new order. */
    @Version
    @Column(nullable = false)
    private Long version;

    /**
     * Starts a checkout: the order is {@link OrderStatus#PENDING} and waits for stock.
     *
     * @param id client-chosen order ID
     * @param customerId the buyer
     * @param cartRevision the cart revision bought
     * @param lines products with name, quantity and price
     * @param now current time
     * @param deadline when to give up waiting
     */
    public Order(UUID id, UUID customerId, long cartRevision, Map<UUID, OrderLine> lines, Instant now,
            Instant deadline) {
        this.id = id;
        this.customerId = customerId;
        this.cartRevision = cartRevision;
        this.lines = new TreeMap<>(lines);
        this.total = lines.values().stream().map(OrderLine::lineTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
        this.status = OrderStatus.PENDING;
        this.step = CheckoutStep.RESERVING_STOCK;
        this.createdAt = now;
        this.updatedAt = now;
        this.deadline = deadline;
    }

    /**
     * Stock is held; payment is next.
     *
     * @param now current time
     */
    public void stockReserved(Instant now) {
        step = CheckoutStep.AUTHORIZING_PAYMENT;
        updatedAt = now;
    }

    /**
     * Payment is authorized; making the stock hold permanent is next. There is no deadline from
     * here: the hold cannot be lost, so the commit always succeeds eventually.
     *
     * @param paymentId the payment's reference
     * @param now current time
     */
    public void paymentAuthorized(String paymentId, Instant now) {
        this.paymentId = paymentId;
        step = CheckoutStep.COMMITTING_STOCK;
        deadline = null;
        updatedAt = now;
    }

    /**
     * Stock is taken for good: the order is confirmed.
     *
     * @param now current time
     */
    public void confirm(Instant now) {
        finish(OrderStatus.CONFIRMED, null, now);
    }

    /**
     * Ends the order without a sale.
     *
     * @param status final status other than {@link OrderStatus#CONFIRMED}
     * @param reason machine-readable reason, such as {@code OUT_OF_STOCK}
     * @param now current time
     */
    public void fail(OrderStatus status, String reason, Instant now) {
        if (status == OrderStatus.CONFIRMED || !status.isFinal()) {
            throw new IllegalArgumentException("Not a failure status: " + status);
        }
        finish(status, reason, now);
    }

    private void finish(OrderStatus status, String reason, Instant now) {
        this.status = status;
        this.failureReason = reason;
        this.step = CheckoutStep.DONE;
        this.deadline = null;
        this.updatedAt = now;
    }

    /**
     * Whether the saga is waiting for a given step's reply.
     *
     * @param expected the step
     * @return {@code true} if the order is in that step
     */
    public boolean isAt(CheckoutStep expected) {
        return step == expected;
    }

    /** @return lines by product ID, ordered by product ID */
    public SortedMap<UUID, OrderLine> getLines() {
        return new TreeMap<>(lines);
    }
}
