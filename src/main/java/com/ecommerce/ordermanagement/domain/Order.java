package com.ecommerce.ordermanagement.domain;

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

/**
 * An order and the state of its checkout saga.
 *
 * <p>The client chooses the order ID, so repeating a checkout request after a lost response is
 * safe. Lines keep the name and price at checkout; later catalog changes do not alter the order.
 * {@code status} is what the customer sees; {@code step} tracks which reply the saga waits for.
 */
@Entity
@Table(name = "orders")
public class Order {

    /** Currency of every amount. */
    public static final String CURRENCY = "USD";

    @Id
    private UUID id;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "cart_revision", nullable = false)
    private long cartRevision;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "order_lines", joinColumns = @JoinColumn(name = "order_id"))
    @MapKeyColumn(name = "product_id")
    private Map<UUID, OrderLine> lines = new TreeMap<>();

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal total;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OrderStatus status;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private SagaStep step;

    @Column(name = "failure_reason", length = 60)
    private String failureReason;

    @Column(name = "payment_id", length = 100)
    private String paymentId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** When the saga gives up if it is still waiting for stock or payment. */
    @Column
    private Instant deadline;

    /** {@code null} until stored, which lets Spring Data persist (not merge) a new order. */
    @Version
    @Column(nullable = false)
    private Long version;

    /** Required by JPA. */
    protected Order() {}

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
        this.step = SagaStep.RESERVING_STOCK;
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
        step = SagaStep.AUTHORIZING_PAYMENT;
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
        step = SagaStep.COMMITTING_STOCK;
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
        this.step = SagaStep.DONE;
        this.deadline = null;
        this.updatedAt = now;
    }

    /**
     * Whether the saga is waiting for a given step's reply.
     *
     * @param expected the step
     * @return {@code true} if the order is in that step
     */
    public boolean isAt(SagaStep expected) {
        return step == expected;
    }

    /** @return the order ID */
    public UUID getId() {
        return id;
    }

    /** @return the buyer */
    public UUID getCustomerId() {
        return customerId;
    }

    /** @return the cart revision bought */
    public long getCartRevision() {
        return cartRevision;
    }

    /** @return lines by product ID, ordered by product ID */
    public SortedMap<UUID, OrderLine> getLines() {
        return new TreeMap<>(lines);
    }

    /** @return the amount to pay in USD */
    public BigDecimal getTotal() {
        return total;
    }

    /** @return the status */
    public OrderStatus getStatus() {
        return status;
    }

    /** @return the saga step */
    public SagaStep getStep() {
        return step;
    }

    /** @return why the order failed, or {@code null} */
    public String getFailureReason() {
        return failureReason;
    }

    /** @return the payment reference once authorized, or {@code null} */
    public String getPaymentId() {
        return paymentId;
    }

    /** @return when it was placed */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /** @return when it last changed */
    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /** @return when the saga gives up, or {@code null} once it no longer can time out */
    public Instant getDeadline() {
        return deadline;
    }
}
