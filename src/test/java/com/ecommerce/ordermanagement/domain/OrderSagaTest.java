package com.ecommerce.ordermanagement.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ecommerce.ordermanagement.config.AppProperties;
import com.ecommerce.ordermanagement.events.OrderEvents;
import com.ecommerce.ordermanagement.events.OutboxWriter;
import com.ecommerce.ordermanagement.events.SagaCommands;
import com.ecommerce.ordermanagement.events.Topics;
import com.ecommerce.ordermanagement.persistence.OrderRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Limit;

class OrderSagaTest {

    private static final Instant PLACED = Instant.parse("2026-12-05T12:00:00Z");
    private static final Instant NOW = PLACED.plusSeconds(10);
    private static final UUID USER = UUID.randomUUID();

    private final OrderRepository orders = mock(OrderRepository.class);
    private final OutboxWriter outbox = mock(OutboxWriter.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final OrderSaga saga = new OrderSaga(orders, outbox, clock, meters);

    private final Order order = new Order(UUID.randomUUID(), USER, 3,
            Map.of(UUID.randomUUID(), new OrderLine("Lamp", 2, new BigDecimal("6.25"))), PLACED, PLACED.plusSeconds(120));
    private final UUID id = order.getId();
    private final String key = id.toString();

    @Test
    void happyPathReservesPaysCommitsAndConfirms() {
        when(orders.findForUpdate(id)).thenReturn(Optional.of(order));

        saga.stockReserved(id);
        verify(outbox).append(Topics.PAYMENT_COMMANDS, key, SagaCommands.AUTHORIZE_PAYMENT,
                new SagaCommands.AuthorizePayment(id, USER, new BigDecimal("12.50")));

        saga.paymentAuthorized(id, "sim_" + id, new BigDecimal("12.5"));
        verify(outbox).append(Topics.INVENTORY_COMMANDS, key, SagaCommands.COMMIT_RESERVATION,
                new SagaCommands.OrderCommand(id));

        saga.reservationCommitted(id);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CONFIRMED);
        verify(outbox).append(eq(Topics.ORDERS), eq(key), eq(OrderEvents.CONFIRMED), eq(OrderEvents.confirmed(order)));
        assertThat(meters.counter("orders.completed", "status", "CONFIRMED").count()).isEqualTo(1);
    }

    @Test
    void rejectedStockEndsTheOrderWithoutCompensation() {
        when(orders.findForUpdate(id)).thenReturn(Optional.of(order));

        saga.stockRejected(id, "OUT_OF_STOCK");

        assertThat(order.getStatus()).isEqualTo(OrderStatus.OUT_OF_STOCK);
        assertThat(order.getFailureReason()).isEqualTo("OUT_OF_STOCK");
        verify(outbox).append(eq(Topics.ORDERS), eq(key), eq(OrderEvents.FAILED), any());
        verify(outbox, never()).append(eq(Topics.INVENTORY_COMMANDS), anyString(), anyString(), any());
    }

    @Test
    void declinedPaymentReleasesTheStock() {
        order.stockReserved(PLACED);
        when(orders.findForUpdate(id)).thenReturn(Optional.of(order));

        saga.paymentDeclined(id, "LIMIT_EXCEEDED");

        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAYMENT_DECLINED);
        verify(outbox).append(Topics.INVENTORY_COMMANDS, key, SagaCommands.RELEASE_RESERVATION,
                new SagaCommands.OrderCommand(id));
        verify(outbox).append(Topics.ORDERS, key, OrderEvents.FAILED,
                new OrderEvents.OrderFailed(id, USER, "PAYMENT_DECLINED", "LIMIT_EXCEEDED"));
    }

    @Test
    void anAuthorizedAmountOtherThanTheTotalCancelsEverything() {
        order.stockReserved(PLACED);
        when(orders.findForUpdate(id)).thenReturn(Optional.of(order));

        saga.paymentAuthorized(id, "sim_1", new BigDecimal("99.00"));

        assertThat(order.getStatus()).isEqualTo(OrderStatus.FAILED);
        assertThat(order.getFailureReason()).isEqualTo("PAYMENT_AMOUNT_MISMATCH");
        var sequence = inOrder(outbox);
        sequence.verify(outbox).append(Topics.PAYMENT_COMMANDS, key, SagaCommands.VOID_PAYMENT, new SagaCommands.OrderCommand(id));
        sequence.verify(outbox).append(Topics.INVENTORY_COMMANDS, key, SagaCommands.RELEASE_RESERVATION,
                new SagaCommands.OrderCommand(id));
    }

    @Test
    void lateDuplicateAndUnknownRepliesAreIgnored() {
        when(orders.findForUpdate(id)).thenReturn(Optional.of(order));
        saga.paymentAuthorized(id, "sim_1", new BigDecimal("12.50"));
        saga.paymentDeclined(id, "x");
        saga.reservationCommitted(id);
        assertThat(order.getStep()).isEqualTo(SagaStep.RESERVING_STOCK);

        order.fail(OrderStatus.FAILED, "CHECKOUT_TIMEOUT", NOW);
        saga.stockReserved(id);
        saga.stockRejected(id, "RESERVATION_RELEASED");
        assertThat(order.getFailureReason()).isEqualTo("CHECKOUT_TIMEOUT");

        UUID unknown = UUID.randomUUID();
        when(orders.findForUpdate(unknown)).thenReturn(Optional.empty());
        saga.stockReserved(unknown);

        verify(outbox, never()).append(anyString(), anyString(), anyString(), any());
    }

    @Test
    void timeoutWhileReservingReleasesStockOnly() {
        Clock late = Clock.fixed(PLACED.plusSeconds(121), ZoneOffset.UTC);
        OrderSaga lateSaga = new OrderSaga(orders, outbox, late, meters);
        when(orders.findForUpdate(id)).thenReturn(Optional.of(order));

        assertThat(lateSaga.expire(id)).isTrue();

        assertThat(order.getStatus()).isEqualTo(OrderStatus.FAILED);
        assertThat(order.getFailureReason()).isEqualTo("CHECKOUT_TIMEOUT");
        verify(outbox).append(Topics.INVENTORY_COMMANDS, key, SagaCommands.RELEASE_RESERVATION, new SagaCommands.OrderCommand(id));
        verify(outbox, never()).append(eq(Topics.PAYMENT_COMMANDS), anyString(), anyString(), any());
    }

    @Test
    void timeoutWhileAuthorizingAlsoVoidsThePayment() {
        order.stockReserved(PLACED);
        Clock late = Clock.fixed(PLACED.plusSeconds(121), ZoneOffset.UTC);
        when(orders.findForUpdate(id)).thenReturn(Optional.of(order));

        assertThat(new OrderSaga(orders, outbox, late, meters).expire(id)).isTrue();

        verify(outbox).append(Topics.PAYMENT_COMMANDS, key, SagaCommands.VOID_PAYMENT, new SagaCommands.OrderCommand(id));
        verify(outbox).append(Topics.INVENTORY_COMMANDS, key, SagaCommands.RELEASE_RESERVATION, new SagaCommands.OrderCommand(id));
    }

    @Test
    void ordersNotYetDueOrAlreadyPaidDoNotExpire() {
        when(orders.findForUpdate(id)).thenReturn(Optional.of(order));
        assertThat(saga.expire(id)).isFalse();

        order.stockReserved(PLACED);
        order.paymentAuthorized("sim_1", PLACED);
        Clock late = Clock.fixed(PLACED.plusSeconds(600), ZoneOffset.UTC);
        assertThat(new OrderSaga(orders, outbox, late, meters).expire(id)).isFalse();
        verify(outbox, never()).append(anyString(), anyString(), anyString(), any());
    }

    @Test
    void sweepCancelsEachOverdueOrderAndSurvivesFailures() {
        UUID first = UUID.randomUUID();
        UUID broken = UUID.randomUUID();
        UUID done = UUID.randomUUID();
        OrderSaga mockSaga = mock(OrderSaga.class);
        AppProperties properties = new AppProperties(new AppProperties.Kafka("/t", false, 1, (short) 1),
                new AppProperties.Outbox(Duration.ofSeconds(1), 1, Duration.ofSeconds(1), Duration.ofDays(1)),
                new AppProperties.Consumer(1, Duration.ofMillis(1), Duration.ofMillis(1)),
                new AppProperties.Checkout(Duration.ofMinutes(2), Duration.ofSeconds(15), 50));
        when(orders.findOverdue(OrderStatus.PENDING, NOW, Limit.of(50))).thenReturn(List.of(first, broken, done));
        when(mockSaga.expire(first)).thenReturn(true);
        when(mockSaga.expire(broken)).thenThrow(new IllegalStateException("lock timeout"));
        when(mockSaga.expire(done)).thenReturn(false);

        assertThat(new CheckoutTimeouts(orders, mockSaga, clock, properties).cancelOverdue()).isEqualTo(1);
        verify(mockSaga).expire(done);
    }
}
