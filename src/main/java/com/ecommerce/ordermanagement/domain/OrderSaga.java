package com.ecommerce.ordermanagement.domain;

import com.ecommerce.ordermanagement.events.OrderEvents;
import com.ecommerce.ordermanagement.events.OutboxWriter;
import com.ecommerce.ordermanagement.events.SagaCommands;
import com.ecommerce.ordermanagement.events.Topics;
import com.ecommerce.ordermanagement.persistence.OrderRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The checkout saga: reacts to inventory and payment replies and sends the next command.
 *
 * <pre>
 * RESERVING_STOCK ── StockReserved ──▶ AUTHORIZING_PAYMENT ── PaymentAuthorized ──▶ COMMITTING_STOCK
 *       │                                    │                                           │
 *  StockRejected                      PaymentDeclined                          ReservationCommitted
 *       ▼                                    ▼ (release stock)                           ▼
 *  OUT_OF_STOCK                       PAYMENT_DECLINED                              CONFIRMED
 *
 * Timeout while reserving or authorizing: FAILED, release stock and void payment.
 * </pre>
 *
 * <p>Every handler locks the order row, so replies and the timeout job never interleave. A reply
 * that does not match the order's current step is a duplicate or arrived after a timeout, and is
 * ignored: the compensating commands already sent undo whatever it reports. Commands and outcome
 * events go through the outbox, in the same transaction as the state change.
 */
@Service
public class OrderSaga {

    private static final Logger log = LoggerFactory.getLogger(OrderSaga.class);

    private final OrderRepository orders;
    private final OutboxWriter outbox;
    private final Clock clock;
    private final MeterRegistry meters;

    /**
     * Creates the saga.
     *
     * @param orders orders
     * @param outbox queues commands and events
     * @param clock clock
     * @param meters counts outcomes
     */
    public OrderSaga(OrderRepository orders, OutboxWriter outbox, Clock clock, MeterRegistry meters) {
        this.orders = orders;
        this.outbox = outbox;
        this.clock = clock;
        this.meters = meters;
    }

    /**
     * Stock is held: ask for payment.
     *
     * @param orderId the order
     */
    @Transactional
    public void stockReserved(UUID orderId) {
        waitingFor(orderId, SagaStep.RESERVING_STOCK, "StockReserved").ifPresent(order -> {
            order.stockReserved(clock.instant());
            outbox.append(Topics.PAYMENT_COMMANDS, key(order), SagaCommands.AUTHORIZE_PAYMENT,
                    new SagaCommands.AuthorizePayment(order.getId(), order.getCustomerId(), order.getTotal()));
        });
    }

    /**
     * Stock could not be held; nothing was reserved or charged.
     *
     * @param orderId the order
     * @param reason inventory's reason
     */
    @Transactional
    public void stockRejected(UUID orderId, String reason) {
        waitingFor(orderId, SagaStep.RESERVING_STOCK, "StockRejected")
                .ifPresent(order -> fail(order, OrderStatus.OUT_OF_STOCK, reason));
    }

    /**
     * Payment is authorized: make the stock hold permanent. An amount other than the order total
     * means the services disagree, so the order is cancelled.
     *
     * @param orderId the order
     * @param paymentId the payment reference
     * @param amount authorized amount
     */
    @Transactional
    public void paymentAuthorized(UUID orderId, String paymentId, BigDecimal amount) {
        waitingFor(orderId, SagaStep.AUTHORIZING_PAYMENT, "PaymentAuthorized").ifPresent(order -> {
            if (amount.compareTo(order.getTotal()) != 0) {
                log.error("Order {} authorized {} but totals {}; cancelling", orderId, amount, order.getTotal());
                voidPayment(order);
                releaseStock(order);
                fail(order, OrderStatus.FAILED, "PAYMENT_AMOUNT_MISMATCH");
                return;
            }
            order.paymentAuthorized(paymentId, clock.instant());
            outbox.append(Topics.INVENTORY_COMMANDS, key(order), SagaCommands.COMMIT_RESERVATION,
                    new SagaCommands.OrderCommand(order.getId()));
        });
    }

    /**
     * Payment was declined: release the held stock.
     *
     * @param orderId the order
     * @param reason payments' reason
     */
    @Transactional
    public void paymentDeclined(UUID orderId, String reason) {
        waitingFor(orderId, SagaStep.AUTHORIZING_PAYMENT, "PaymentDeclined").ifPresent(order -> {
            releaseStock(order);
            fail(order, OrderStatus.PAYMENT_DECLINED, reason);
        });
    }

    /**
     * Stock is taken: the order is confirmed and the cart service empties the cart.
     *
     * @param orderId the order
     */
    @Transactional
    public void reservationCommitted(UUID orderId) {
        waitingFor(orderId, SagaStep.COMMITTING_STOCK, "ReservationCommitted").ifPresent(order -> {
            order.confirm(clock.instant());
            outbox.append(Topics.ORDERS, key(order), OrderEvents.CONFIRMED, OrderEvents.confirmed(order));
            meters.counter("orders.completed", "status", OrderStatus.CONFIRMED.name()).increment();
        });
    }

    /**
     * Cancels an order still waiting for stock or payment after its deadline. Release and void are
     * safe to send even if the reservation or payment never happened: both services record them
     * and refuse a late reserve or authorize for the order.
     *
     * @param orderId the order
     * @return whether the order was cancelled
     */
    @Transactional
    public boolean expire(UUID orderId) {
        Instant now = clock.instant();
        Optional<Order> found = orders.findForUpdate(orderId)
                .filter(order -> order.getDeadline() != null && order.getDeadline().isBefore(now));
        if (found.isEmpty()) {
            return false;
        }
        Order order = found.get();
        log.warn("Order {} timed out in step {}; cancelling", orderId, order.getStep());
        if (order.isAt(SagaStep.AUTHORIZING_PAYMENT)) {
            voidPayment(order);
        }
        releaseStock(order);
        fail(order, OrderStatus.FAILED, "CHECKOUT_TIMEOUT");
        return true;
    }

    private Optional<Order> waitingFor(UUID orderId, SagaStep step, String reply) {
        Optional<Order> order = orders.findForUpdate(orderId);
        if (order.isEmpty()) {
            log.warn("{} for unknown order {}", reply, orderId);
            return Optional.empty();
        }
        if (!order.get().isAt(step)) {
            log.info("Ignoring {} for order {} in step {}", reply, orderId, order.get().getStep());
            return Optional.empty();
        }
        return order;
    }

    private void fail(Order order, OrderStatus status, String reason) {
        order.fail(status, reason, clock.instant());
        outbox.append(Topics.ORDERS, key(order), OrderEvents.FAILED, OrderEvents.failed(order));
        meters.counter("orders.completed", "status", status.name()).increment();
    }

    private void releaseStock(Order order) {
        outbox.append(Topics.INVENTORY_COMMANDS, key(order), SagaCommands.RELEASE_RESERVATION,
                new SagaCommands.OrderCommand(order.getId()));
    }

    private void voidPayment(Order order) {
        outbox.append(Topics.PAYMENT_COMMANDS, key(order), SagaCommands.VOID_PAYMENT,
                new SagaCommands.OrderCommand(order.getId()));
    }

    private static String key(Order order) {
        return order.getId().toString();
    }
}
