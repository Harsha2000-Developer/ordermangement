package com.ecommerce.ordermanagement.domain;

import com.ecommerce.ordermanagement.config.AppProperties;
import com.ecommerce.ordermanagement.events.OutboxWriter;
import com.ecommerce.ordermanagement.events.SagaCommands;
import com.ecommerce.ordermanagement.events.Topics;
import com.ecommerce.ordermanagement.persistence.KnownCartRepository;
import com.ecommerce.ordermanagement.persistence.KnownProductRepository;
import com.ecommerce.ordermanagement.persistence.OrderRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Places orders and reads them back.
 *
 * <p>Placing an order never calls another service. It prices the customer's cart from this
 * service's copies of carts and products, stores the order as {@link OrderStatus#PENDING} and
 * queues the first saga command ({@code ReserveStock}) in the same transaction. {@link OrderSaga}
 * takes it from there.
 */
@Service
public class CheckoutService {

    private final OrderRepository orders;
    private final KnownCartRepository carts;
    private final KnownProductRepository products;
    private final OutboxWriter outbox;
    private final Clock clock;
    private final Duration timeout;
    private final MeterRegistry meters;

    /**
     * Creates the service.
     *
     * @param orders orders
     * @param carts cart copies
     * @param products product copies
     * @param outbox queues saga commands
     * @param clock clock
     * @param properties supplies the checkout timeout
     * @param meters counts placed orders
     */
    public CheckoutService(OrderRepository orders, KnownCartRepository carts, KnownProductRepository products,
            OutboxWriter outbox, Clock clock, AppProperties properties, MeterRegistry meters) {
        this.orders = orders;
        this.carts = carts;
        this.products = products;
        this.outbox = outbox;
        this.clock = clock;
        this.timeout = properties.checkout().timeout();
        this.meters = meters;
    }

    /**
     * Places an order for a revision of the customer's cart. Repeating the same request returns
     * the existing order, so clients can retry safely.
     *
     * @param orderId client-chosen order ID
     * @param customerId the buyer
     * @param cartRevision the cart revision the customer saw and wants to buy
     * @return the order and whether this call created it
     * @throws ConflictException {@code ORDER_ID_IN_USE}, {@code CART_ALREADY_ORDERED},
     *     {@code CART_NOT_SYNCED} (retry shortly), {@code CART_CHANGED}, {@code CART_EMPTY},
     *     {@code PRODUCT_UNAVAILABLE} or {@code CONCURRENT_CHECKOUT}
     */
    @Transactional
    public Placement place(UUID orderId, UUID customerId, long cartRevision) {
        var existing = orders.findById(orderId);
        if (existing.isPresent()) {
            Order order = existing.get();
            if (order.getCustomerId().equals(customerId) && order.getCartRevision() == cartRevision) {
                return new Placement(order, false);
            }
            throw new ConflictException("ORDER_ID_IN_USE", "Order ID " + orderId + " is already used by another checkout");
        }
        orders.findByCustomerIdAndCartRevision(customerId, cartRevision).ifPresent(order -> {
            throw new ConflictException("CART_ALREADY_ORDERED",
                    "Cart revision " + cartRevision + " was already ordered as " + order.getId());
        });

        KnownCart cart = carts.findById(customerId).orElse(null);
        long known = cart == null ? -1 : cart.getRevision();
        if (known < cartRevision) {
            throw new ConflictException("CART_NOT_SYNCED",
                    "Cart revision " + cartRevision + " has not reached checkout yet; retry in a moment");
        }
        if (known > cartRevision) {
            throw new ConflictException("CART_CHANGED",
                    "The cart changed since revision " + cartRevision + "; review it and check out revision " + known);
        }
        if (cart.getItems().isEmpty()) {
            throw new ConflictException("CART_EMPTY", "The cart is empty");
        }

        Map<UUID, OrderLine> lines = new TreeMap<>();
        List<UUID> unavailable = new ArrayList<>();
        cart.getItems().forEach((productId, quantity) -> products.findById(productId)
                .filter(KnownProduct::isActive)
                .ifPresentOrElse(product -> lines.put(productId, new OrderLine(product.getName(), quantity, product.getPrice())),
                        () -> unavailable.add(productId)));
        if (!unavailable.isEmpty()) {
            throw new ConflictException("PRODUCT_UNAVAILABLE", "No longer on sale: " + unavailable);
        }

        Instant now = clock.instant();
        Order order = new Order(orderId, customerId, cartRevision, lines, now, now.plus(timeout));
        try {
            orders.saveAndFlush(order);
        } catch (DataIntegrityViolationException exception) {
            // Another request with this order ID or cart revision won the race; the client retries.
            throw new ConflictException("CONCURRENT_CHECKOUT", "Another checkout for this cart is in progress; retry");
        }
        List<SagaCommands.Item> items = lines.entrySet().stream()
                .map(line -> new SagaCommands.Item(line.getKey(), line.getValue().quantity())).toList();
        outbox.append(Topics.INVENTORY_COMMANDS, orderId.toString(), SagaCommands.RESERVE_STOCK,
                new SagaCommands.ReserveStock(orderId, items));
        meters.counter("orders.placed").increment();
        return new Placement(order, true);
    }

    /**
     * Returns an order its customer, or an admin, may see. Other callers get the same 404 as for a
     * missing order, so order IDs cannot be probed.
     *
     * @param orderId the order
     * @param callerId the caller
     * @param admin whether the caller is an admin
     * @return the order
     * @throws NotFoundException {@code ORDER_NOT_FOUND}
     */
    @Transactional(readOnly = true)
    public Order get(UUID orderId, UUID callerId, boolean admin) {
        return orders.findById(orderId)
                .filter(order -> admin || order.getCustomerId().equals(callerId))
                .orElseThrow(() -> new NotFoundException("ORDER_NOT_FOUND", "Order " + orderId + " not found"));
    }

    /**
     * Lists a customer's orders.
     *
     * @param customerId the customer
     * @param pageable page and sort
     * @return one page
     */
    @Transactional(readOnly = true)
    public Page<Order> list(UUID customerId, Pageable pageable) {
        return orders.findByCustomerId(customerId, pageable);
    }

    /**
     * The result of placing an order.
     *
     * @param order the order
     * @param created {@code true} if this call created it, {@code false} for a repeated request
     */
    public record Placement(Order order, boolean created) {}
}
