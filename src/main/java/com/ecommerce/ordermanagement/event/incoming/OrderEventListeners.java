package com.ecommerce.ordermanagement.event.incoming;

import com.ecommerce.ordermanagement.event.KafkaTopics;
import com.ecommerce.ordermanagement.event.incoming.IncomingEventPayloads.CartChanged;
import com.ecommerce.ordermanagement.event.incoming.IncomingEventPayloads.CartItem;
import com.ecommerce.ordermanagement.event.incoming.IncomingEventPayloads.OrderReply;
import com.ecommerce.ordermanagement.event.incoming.IncomingEventPayloads.PaymentAuthorized;
import com.ecommerce.ordermanagement.event.incoming.IncomingEventPayloads.ProductSnapshot;
import com.ecommerce.ordermanagement.event.incoming.IncomingEventPayloads.Refusal;
import com.ecommerce.ordermanagement.service.CheckoutProcess;
import com.ecommerce.ordermanagement.service.CartAndProductCopyService;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Consumes catalog snapshots and saga replies. Each message is handled once: its ID goes into the
 * inbox in the same transaction as its effects. Event types this service does not use (such as
 * {@code ReservationReleased} and {@code PaymentVoided}) are skipped.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class OrderEventListeners {

    private final IncomingEventReader parser;
    private final DuplicateEventFilter inbox;
    private final CartAndProductCopyService cartAndProductCopyService;
    private final CheckoutProcess checkoutProcess;

    /**
     * Keeps cart copies current.
     *
     * @param record the Kafka record
     */
    @KafkaListener(id = "orders-carts", topics = KafkaTopics.CARTS)
    @Transactional
    public void onCart(ConsumerRecord<String, String> record) {
        IncomingEvent event = parser.envelope(record.value());
        if (!inbox.firstDelivery(event)) {
            return;
        }
        if (IncomingEventPayloads.CART_CHANGED.equals(event.type())) {
            CartChanged cart = parser.data(event, CartChanged.class);
            Map<UUID, Integer> items;
            try {
                items = cart.items().stream().collect(Collectors.toMap(CartItem::productId, CartItem::quantity));
            } catch (IllegalStateException duplicate) {
                throw new BadEventException("Cart " + cart.userId() + " lists a product twice", duplicate);
            }
            cartAndProductCopyService.saveCartCopy(cart.userId(), cart.revision(), items);
        } else {
            skip(event, record);
        }
    }

    /**
     * Keeps product names, prices and availability current.
     *
     * @param record the Kafka record
     */
    @KafkaListener(id = "orders-products", topics = KafkaTopics.PRODUCTS)
    @Transactional
    public void onProduct(ConsumerRecord<String, String> record) {
        IncomingEvent event = parser.envelope(record.value());
        if (!inbox.firstDelivery(event)) {
            return;
        }
        switch (event.type()) {
            case IncomingEventPayloads.PRODUCT_CREATED, IncomingEventPayloads.PRODUCT_UPDATED -> {
                ProductSnapshot product = parser.data(event, ProductSnapshot.class);
                cartAndProductCopyService.saveProductCopy(product.productId(), product.name(), product.price(), product.active(),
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
    @KafkaListener(id = "orders-inventory", topics = KafkaTopics.INVENTORY)
    @Transactional
    public void onInventory(ConsumerRecord<String, String> record) {
        IncomingEvent event = parser.envelope(record.value());
        if (!inbox.firstDelivery(event)) {
            return;
        }
        switch (event.type()) {
            case IncomingEventPayloads.STOCK_RESERVED -> checkoutProcess.stockReserved(parser.data(event, OrderReply.class).orderId());
            case IncomingEventPayloads.STOCK_REJECTED -> {
                Refusal refusal = parser.data(event, Refusal.class);
                checkoutProcess.stockRejected(refusal.orderId(), refusal.reason());
            }
            case IncomingEventPayloads.RESERVATION_COMMITTED ->
                    checkoutProcess.reservationCommitted(parser.data(event, OrderReply.class).orderId());
            default -> skip(event, record);
        }
    }

    /**
     * Applies payment replies to the saga.
     *
     * @param record the Kafka record
     */
    @KafkaListener(id = "orders-payments", topics = KafkaTopics.PAYMENTS)
    @Transactional
    public void onPayment(ConsumerRecord<String, String> record) {
        IncomingEvent event = parser.envelope(record.value());
        if (!inbox.firstDelivery(event)) {
            return;
        }
        switch (event.type()) {
            case IncomingEventPayloads.PAYMENT_AUTHORIZED -> {
                PaymentAuthorized payment = parser.data(event, PaymentAuthorized.class);
                checkoutProcess.paymentAuthorized(payment.orderId(), payment.paymentId(), payment.amount());
            }
            case IncomingEventPayloads.PAYMENT_DECLINED -> {
                Refusal refusal = parser.data(event, Refusal.class);
                checkoutProcess.paymentDeclined(refusal.orderId(), refusal.reason());
            }
            default -> skip(event, record);
        }
    }

    private static void skip(IncomingEvent event, ConsumerRecord<String, String> record) {
        log.debug("Ignoring event type {} on {}", event.type(), record.topic());
    }
}
