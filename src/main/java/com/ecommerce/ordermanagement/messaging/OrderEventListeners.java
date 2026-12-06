package com.ecommerce.ordermanagement.messaging;

import com.ecommerce.ordermanagement.domain.CatalogService;
import com.ecommerce.ordermanagement.domain.OrderSaga;
import com.ecommerce.ordermanagement.events.Topics;
import com.ecommerce.ordermanagement.messaging.InboundMessages.CartChanged;
import com.ecommerce.ordermanagement.messaging.InboundMessages.CartItem;
import com.ecommerce.ordermanagement.messaging.InboundMessages.OrderReply;
import com.ecommerce.ordermanagement.messaging.InboundMessages.PaymentAuthorized;
import com.ecommerce.ordermanagement.messaging.InboundMessages.ProductSnapshot;
import com.ecommerce.ordermanagement.messaging.InboundMessages.Refusal;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Consumes catalog snapshots and saga replies. Each message is handled once: its ID goes into the
 * inbox in the same transaction as its effects. Event types this service does not use (such as
 * {@code ReservationReleased} and {@code PaymentVoided}) are skipped.
 */
@Component
public class OrderEventListeners {

    private static final Logger log = LoggerFactory.getLogger(OrderEventListeners.class);

    private final EventParser parser;
    private final Inbox inbox;
    private final CatalogService catalog;
    private final OrderSaga saga;

    /**
     * Creates the listeners.
     *
     * @param parser reads envelopes and payloads
     * @param inbox drops duplicates
     * @param catalog cart and product copies
     * @param saga the checkout saga
     */
    public OrderEventListeners(EventParser parser, Inbox inbox, CatalogService catalog, OrderSaga saga) {
        this.parser = parser;
        this.inbox = inbox;
        this.catalog = catalog;
        this.saga = saga;
    }

    /**
     * Keeps cart copies current.
     *
     * @param record the Kafka record
     */
    @KafkaListener(id = "orders-carts", topics = Topics.CARTS)
    @Transactional
    public void onCart(ConsumerRecord<String, String> record) {
        IncomingEvent event = parser.envelope(record.value());
        if (!inbox.firstDelivery(event)) {
            return;
        }
        if (InboundMessages.CART_CHANGED.equals(event.type())) {
            CartChanged cart = parser.data(event, CartChanged.class);
            Map<UUID, Integer> items;
            try {
                items = cart.items().stream().collect(Collectors.toMap(CartItem::productId, CartItem::quantity));
            } catch (IllegalStateException duplicate) {
                throw new NonRetryableEventException("Cart " + cart.userId() + " lists a product twice", duplicate);
            }
            catalog.applyCart(cart.userId(), cart.revision(), items);
        } else {
            skip(event, record);
        }
    }

    /**
     * Keeps product names, prices and availability current.
     *
     * @param record the Kafka record
     */
    @KafkaListener(id = "orders-products", topics = Topics.PRODUCTS)
    @Transactional
    public void onProduct(ConsumerRecord<String, String> record) {
        IncomingEvent event = parser.envelope(record.value());
        if (!inbox.firstDelivery(event)) {
            return;
        }
        switch (event.type()) {
            case InboundMessages.PRODUCT_CREATED, InboundMessages.PRODUCT_UPDATED -> {
                ProductSnapshot product = parser.data(event, ProductSnapshot.class);
                catalog.applyProduct(product.productId(), product.name(), product.price(), product.active(),
                        product.revision());
            }
            default -> skip(event, record);
        }
    }

    /**
     * Applies inventory replies to the saga.
     *
     * @param record the Kafka record
     */
    @KafkaListener(id = "orders-inventory", topics = Topics.INVENTORY)
    @Transactional
    public void onInventory(ConsumerRecord<String, String> record) {
        IncomingEvent event = parser.envelope(record.value());
        if (!inbox.firstDelivery(event)) {
            return;
        }
        switch (event.type()) {
            case InboundMessages.STOCK_RESERVED -> saga.stockReserved(parser.data(event, OrderReply.class).orderId());
            case InboundMessages.STOCK_REJECTED -> {
                Refusal refusal = parser.data(event, Refusal.class);
                saga.stockRejected(refusal.orderId(), refusal.reason());
            }
            case InboundMessages.RESERVATION_COMMITTED ->
                    saga.reservationCommitted(parser.data(event, OrderReply.class).orderId());
            default -> skip(event, record);
        }
    }

    /**
     * Applies payment replies to the saga.
     *
     * @param record the Kafka record
     */
    @KafkaListener(id = "orders-payments", topics = Topics.PAYMENTS)
    @Transactional
    public void onPayment(ConsumerRecord<String, String> record) {
        IncomingEvent event = parser.envelope(record.value());
        if (!inbox.firstDelivery(event)) {
            return;
        }
        switch (event.type()) {
            case InboundMessages.PAYMENT_AUTHORIZED -> {
                PaymentAuthorized payment = parser.data(event, PaymentAuthorized.class);
                saga.paymentAuthorized(payment.orderId(), payment.paymentId(), payment.amount());
            }
            case InboundMessages.PAYMENT_DECLINED -> {
                Refusal refusal = parser.data(event, Refusal.class);
                saga.paymentDeclined(refusal.orderId(), refusal.reason());
            }
            default -> skip(event, record);
        }
    }

    private static void skip(IncomingEvent event, ConsumerRecord<String, String> record) {
        log.debug("Ignoring event type {} on {}", event.type(), record.topic());
    }
}
