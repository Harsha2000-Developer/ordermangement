package com.ecommerce.ordermanagement.event.incoming;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ecommerce.ordermanagement.service.CheckoutProcess;
import com.ecommerce.ordermanagement.service.CartAndProductCopyService;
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

    private final IncomingEventReader parser = new IncomingEventReader(JsonMapper.builder().findAndAddModules().build(),
            Validation.buildDefaultValidatorFactory().getValidator());
    private final DuplicateEventFilter inbox = mock(DuplicateEventFilter.class);
    private final CartAndProductCopyService cartAndProductCopyService = mock(CartAndProductCopyService.class);
    private final CheckoutProcess checkoutProcess = mock(CheckoutProcess.class);
    private final OrderEventListeners listeners = new OrderEventListeners(parser, inbox, cartAndProductCopyService, checkoutProcess);

    @Test
    void routesCatalogSnapshots() {
        when(inbox.firstDelivery(any())).thenReturn(true);

        listeners.onCart(record(IncomingEventPayloads.CART_CHANGED,
                "{\"userId\":\"%s\",\"revision\":4,\"items\":[{\"productId\":\"%s\",\"quantity\":2}]}".formatted(USER, PRODUCT)));
        listeners.onProduct(record(IncomingEventPayloads.PRODUCT_CREATED,
                "{\"productId\":\"%s\",\"name\":\"Lamp\",\"price\":19.90,\"active\":true,\"revision\":0}".formatted(PRODUCT)));

        verify(cartAndProductCopyService).saveCartCopy(USER, 4, Map.of(PRODUCT, 2));
        verify(cartAndProductCopyService).saveProductCopy(PRODUCT, "Lamp", new BigDecimal("19.90"), true, 0);
    }

    @Test
    void routesSagaReplies() {
        when(inbox.firstDelivery(any())).thenReturn(true);

        listeners.onInventory(record(IncomingEventPayloads.STOCK_RESERVED, "{\"orderId\":\"%s\"}".formatted(ORDER)));
        listeners.onInventory(record(IncomingEventPayloads.STOCK_REJECTED,
                "{\"orderId\":\"%s\",\"reason\":\"OUT_OF_STOCK\",\"productIds\":[]}".formatted(ORDER)));
        listeners.onInventory(record(IncomingEventPayloads.RESERVATION_COMMITTED, "{\"orderId\":\"%s\"}".formatted(ORDER)));
        listeners.onPayment(record(IncomingEventPayloads.PAYMENT_AUTHORIZED,
                "{\"orderId\":\"%s\",\"paymentId\":\"sim_1\",\"amount\":12.50}".formatted(ORDER)));
        listeners.onPayment(record(IncomingEventPayloads.PAYMENT_DECLINED,
                "{\"orderId\":\"%s\",\"reason\":\"LIMIT_EXCEEDED\"}".formatted(ORDER)));

        verify(checkoutProcess).stockReserved(ORDER);
        verify(checkoutProcess).stockRejected(ORDER, "OUT_OF_STOCK");
        verify(checkoutProcess).reservationCommitted(ORDER);
        verify(checkoutProcess).paymentAuthorized(ORDER, "sim_1", new BigDecimal("12.50"));
        verify(checkoutProcess).paymentDeclined(ORDER, "LIMIT_EXCEEDED");
    }

    @Test
    void ignoresOtherTypesAndDuplicates() {
        when(inbox.firstDelivery(any())).thenReturn(true);
        listeners.onCart(record("com.ecommerce.carts.Other", "{}"));
        listeners.onProduct(record("com.ecommerce.products.Other", "{}"));
        listeners.onInventory(record("com.ecommerce.inventory.ReservationReleased", "{}"));
        listeners.onPayment(record("com.ecommerce.payments.PaymentVoided", "{}"));

        when(inbox.firstDelivery(any())).thenReturn(false);
        listeners.onCart(record(IncomingEventPayloads.CART_CHANGED, "{}"));
        listeners.onProduct(record(IncomingEventPayloads.PRODUCT_CREATED, "{}"));
        listeners.onInventory(record(IncomingEventPayloads.STOCK_RESERVED, "{}"));
        listeners.onPayment(record(IncomingEventPayloads.PAYMENT_DECLINED, "{}"));

        verifyNoInteractions(cartAndProductCopyService, checkoutProcess);
    }

    @Test
    void invalidPayloadsAreNotRetried() {
        when(inbox.firstDelivery(any())).thenReturn(true);

        assertThatThrownBy(() -> listeners.onPayment(record(IncomingEventPayloads.PAYMENT_AUTHORIZED,
                "{\"orderId\":\"%s\",\"paymentId\":\"\",\"amount\":0}".formatted(ORDER))))
                .isInstanceOf(BadEventException.class);
        assertThatThrownBy(() -> listeners.onCart(record(IncomingEventPayloads.CART_CHANGED,
                "{\"userId\":\"%s\",\"revision\":1,\"items\":[{\"productId\":\"%s\",\"quantity\":1},{\"productId\":\"%s\",\"quantity\":2}]}"
                        .formatted(USER, PRODUCT, PRODUCT))))
                .isInstanceOf(BadEventException.class);
    }

    private static ConsumerRecord<String, String> record(String type, String data) {
        return new ConsumerRecord<>("topic", 0, 0, "key", """
                {"id":"%s","type":"%s","source":"/test","subject":"s","time":"2026-12-05T12:00:00Z",
                 "dataVersion":1,"data":%s}""".formatted(UUID.randomUUID(), type, data));
    }
}
