package com.ecommerce.ordermanagement.messaging;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ecommerce.ordermanagement.domain.CatalogService;
import com.ecommerce.ordermanagement.domain.OrderSaga;
import jakarta.validation.Validation;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class OrderEventListenersTest {

    private static final UUID USER = UUID.randomUUID();
    private static final UUID PRODUCT = UUID.randomUUID();
    private static final UUID ORDER = UUID.randomUUID();

    private final EventParser parser = new EventParser(JsonMapper.builder().findAndAddModules().build(),
            Validation.buildDefaultValidatorFactory().getValidator());
    private final Inbox inbox = mock(Inbox.class);
    private final CatalogService catalog = mock(CatalogService.class);
    private final OrderSaga saga = mock(OrderSaga.class);
    private final OrderEventListeners listeners = new OrderEventListeners(parser, inbox, catalog, saga);

    @Test
    void routesCatalogSnapshots() {
        when(inbox.firstDelivery(any())).thenReturn(true);

        listeners.onCart(record(InboundMessages.CART_CHANGED,
                "{\"userId\":\"%s\",\"revision\":4,\"items\":[{\"productId\":\"%s\",\"quantity\":2}]}".formatted(USER, PRODUCT)));
        listeners.onProduct(record(InboundMessages.PRODUCT_CREATED,
                "{\"productId\":\"%s\",\"name\":\"Lamp\",\"price\":19.90,\"active\":true,\"revision\":0}".formatted(PRODUCT)));

        verify(catalog).applyCart(USER, 4, Map.of(PRODUCT, 2));
        verify(catalog).applyProduct(PRODUCT, "Lamp", new BigDecimal("19.90"), true, 0);
    }

    @Test
    void routesSagaReplies() {
        when(inbox.firstDelivery(any())).thenReturn(true);

        listeners.onInventory(record(InboundMessages.STOCK_RESERVED, "{\"orderId\":\"%s\"}".formatted(ORDER)));
        listeners.onInventory(record(InboundMessages.STOCK_REJECTED,
                "{\"orderId\":\"%s\",\"reason\":\"OUT_OF_STOCK\",\"productIds\":[]}".formatted(ORDER)));
        listeners.onInventory(record(InboundMessages.RESERVATION_COMMITTED, "{\"orderId\":\"%s\"}".formatted(ORDER)));
        listeners.onPayment(record(InboundMessages.PAYMENT_AUTHORIZED,
                "{\"orderId\":\"%s\",\"paymentId\":\"sim_1\",\"amount\":12.50}".formatted(ORDER)));
        listeners.onPayment(record(InboundMessages.PAYMENT_DECLINED,
                "{\"orderId\":\"%s\",\"reason\":\"LIMIT_EXCEEDED\"}".formatted(ORDER)));

        verify(saga).stockReserved(ORDER);
        verify(saga).stockRejected(ORDER, "OUT_OF_STOCK");
        verify(saga).reservationCommitted(ORDER);
        verify(saga).paymentAuthorized(ORDER, "sim_1", new BigDecimal("12.50"));
        verify(saga).paymentDeclined(ORDER, "LIMIT_EXCEEDED");
    }

    @Test
    void ignoresOtherTypesAndDuplicates() {
        when(inbox.firstDelivery(any())).thenReturn(true);
        listeners.onCart(record("com.ecommerce.carts.Other", "{}"));
        listeners.onProduct(record("com.ecommerce.products.Other", "{}"));
        listeners.onInventory(record("com.ecommerce.inventory.ReservationReleased", "{}"));
        listeners.onPayment(record("com.ecommerce.payments.PaymentVoided", "{}"));

        when(inbox.firstDelivery(any())).thenReturn(false);
        listeners.onCart(record(InboundMessages.CART_CHANGED, "{}"));
        listeners.onProduct(record(InboundMessages.PRODUCT_CREATED, "{}"));
        listeners.onInventory(record(InboundMessages.STOCK_RESERVED, "{}"));
        listeners.onPayment(record(InboundMessages.PAYMENT_DECLINED, "{}"));

        verifyNoInteractions(catalog, saga);
    }

    @Test
    void invalidPayloadsAreNotRetried() {
        when(inbox.firstDelivery(any())).thenReturn(true);

        assertThatThrownBy(() -> listeners.onPayment(record(InboundMessages.PAYMENT_AUTHORIZED,
                "{\"orderId\":\"%s\",\"paymentId\":\"\",\"amount\":0}".formatted(ORDER))))
                .isInstanceOf(NonRetryableEventException.class);
        assertThatThrownBy(() -> listeners.onCart(record(InboundMessages.CART_CHANGED,
                "{\"userId\":\"%s\",\"revision\":1,\"items\":[{\"productId\":\"%s\",\"quantity\":1},{\"productId\":\"%s\",\"quantity\":2}]}"
                        .formatted(USER, PRODUCT, PRODUCT))))
                .isInstanceOf(NonRetryableEventException.class);
    }

    private static ConsumerRecord<String, String> record(String type, String data) {
        return new ConsumerRecord<>("topic", 0, 0, "key", """
                {"id":"%s","type":"%s","source":"/test","subject":"s","time":"2026-12-05T12:00:00Z",
                 "dataVersion":1,"data":%s}""".formatted(UUID.randomUUID(), type, data));
    }
}
