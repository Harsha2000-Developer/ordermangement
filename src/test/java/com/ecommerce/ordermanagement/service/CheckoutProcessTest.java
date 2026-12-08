package com.ecommerce.ordermanagement.service;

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
import com.ecommerce.ordermanagement.event.KafkaTopics;
import com.ecommerce.ordermanagement.event.outgoing.CheckoutCommands;
import com.ecommerce.ordermanagement.event.outgoing.EventPublisher;
import com.ecommerce.ordermanagement.event.outgoing.OrderEvents;
import com.ecommerce.ordermanagement.model.CheckoutStep;
import com.ecommerce.ordermanagement.model.Order;
import com.ecommerce.ordermanagement.model.OrderLine;
import com.ecommerce.ordermanagement.model.OrderStatus;
import com.ecommerce.ordermanagement.repository.OrderRepository;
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

class CheckoutProcessTest {

    private static final Instant PLACED = Instant.parse("2026-12-05T12:00:00Z");
    private static final Instant NOW = PLACED.plusSeconds(10);
    private static final UUID USER = UUID.randomUUID();

    private final OrderRepository orderRepository = mock(OrderRepository.class);
    private final EventPublisher eventPublisher = mock(EventPublisher.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final CheckoutProcess checkoutProcess = new CheckoutProcess(orderRepository, eventPublisher, clock, meters);

    private final Order order = new Order(UUID.randomUUID(), USER, 3,
            Map.of(UUID.randomUUID(), new OrderLine("Lamp", 2, new BigDecimal("6.25"))), PLACED, PLACED.plusSeconds(120));
    private final UUID id = order.getId();
    private final String key = id.toString();

    @Test
    void happyPathReservesPaysCommitsAndConfirms() {
        when(orderRepository.findForUpdate(id)).thenReturn(Optional.of(order));

        checkoutProcess.stockReserved(id);
        verify(eventPublisher).publish(KafkaTopics.PAYMENT_COMMANDS, key, CheckoutCommands.AUTHORIZE_PAYMENT,
                new CheckoutCommands.AuthorizePayment(id, USER, new BigDecimal("12.50")));

        checkoutProcess.paymentAuthorized(id, "sim_" + id, new BigDecimal("12.5"));
        verify(eventPublisher).publish(KafkaTopics.INVENTORY_COMMANDS, key, CheckoutCommands.COMMIT_RESERVATION,
                new CheckoutCommands.OrderCommand(id));

        checkoutProcess.reservationCommitted(id);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CONFIRMED);
        verify(eventPublisher).publish(eq(KafkaTopics.ORDERS), eq(key), eq(OrderEvents.CONFIRMED), eq(OrderEvents.confirmed(order)));
        assertThat(meters.counter("orders.completed", "status", "CONFIRMED").count()).isEqualTo(1);
    }

    @Test
    void rejectedStockEndsTheOrderWithoutCompensation() {
        when(orderRepository.findForUpdate(id)).thenReturn(Optional.of(order));

        checkoutProcess.stockRejected(id, "OUT_OF_STOCK");

        assertThat(order.getStatus()).isEqualTo(OrderStatus.OUT_OF_STOCK);
        assertThat(order.getFailureReason()).isEqualTo("OUT_OF_STOCK");
        verify(eventPublisher).publish(eq(KafkaTopics.ORDERS), eq(key), eq(OrderEvents.FAILED), any());
        verify(eventPublisher, never()).publish(eq(KafkaTopics.INVENTORY_COMMANDS), anyString(), anyString(), any());
    }

    @Test
    void declinedPaymentReleasesTheStock() {
        order.stockReserved(PLACED);
        when(orderRepository.findForUpdate(id)).thenReturn(Optional.of(order));

        checkoutProcess.paymentDeclined(id, "LIMIT_EXCEEDED");

        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAYMENT_DECLINED);
        verify(eventPublisher).publish(KafkaTopics.INVENTORY_COMMANDS, key, CheckoutCommands.RELEASE_RESERVATION,
                new CheckoutCommands.OrderCommand(id));
        verify(eventPublisher).publish(KafkaTopics.ORDERS, key, OrderEvents.FAILED,
                new OrderEvents.OrderFailed(id, USER, "PAYMENT_DECLINED", "LIMIT_EXCEEDED"));
    }

    @Test
    void anAuthorizedAmountOtherThanTheTotalCancelsEverything() {
        order.stockReserved(PLACED);
        when(orderRepository.findForUpdate(id)).thenReturn(Optional.of(order));

        checkoutProcess.paymentAuthorized(id, "sim_1", new BigDecimal("99.00"));

        assertThat(order.getStatus()).isEqualTo(OrderStatus.FAILED);
        assertThat(order.getFailureReason()).isEqualTo("PAYMENT_AMOUNT_MISMATCH");
        var sequence = inOrder(eventPublisher);
        sequence.verify(eventPublisher).publish(KafkaTopics.PAYMENT_COMMANDS, key, CheckoutCommands.VOID_PAYMENT, new CheckoutCommands.OrderCommand(id));
        sequence.verify(eventPublisher).publish(KafkaTopics.INVENTORY_COMMANDS, key, CheckoutCommands.RELEASE_RESERVATION,
                new CheckoutCommands.OrderCommand(id));
    }

    @Test
    void lateDuplicateAndUnknownRepliesAreIgnored() {
        when(orderRepository.findForUpdate(id)).thenReturn(Optional.of(order));
        checkoutProcess.paymentAuthorized(id, "sim_1", new BigDecimal("12.50"));
        checkoutProcess.paymentDeclined(id, "x");
        checkoutProcess.reservationCommitted(id);
        assertThat(order.getStep()).isEqualTo(CheckoutStep.RESERVING_STOCK);

        order.fail(OrderStatus.FAILED, "CHECKOUT_TIMEOUT", NOW);
        checkoutProcess.stockReserved(id);
        checkoutProcess.stockRejected(id, "RESERVATION_RELEASED");
        assertThat(order.getFailureReason()).isEqualTo("CHECKOUT_TIMEOUT");

        UUID unknown = UUID.randomUUID();
        when(orderRepository.findForUpdate(unknown)).thenReturn(Optional.empty());
        checkoutProcess.stockReserved(unknown);

        verify(eventPublisher, never()).publish(anyString(), anyString(), anyString(), any());
    }

    @Test
    void timeoutWhileReservingReleasesStockOnly() {
        Clock late = Clock.fixed(PLACED.plusSeconds(121), ZoneOffset.UTC);
        CheckoutProcess lateCheckoutProcess = new CheckoutProcess(orderRepository, eventPublisher, late, meters);
        when(orderRepository.findForUpdate(id)).thenReturn(Optional.of(order));

        assertThat(lateCheckoutProcess.cancelIfOverdue(id)).isTrue();

        assertThat(order.getStatus()).isEqualTo(OrderStatus.FAILED);
        assertThat(order.getFailureReason()).isEqualTo("CHECKOUT_TIMEOUT");
        verify(eventPublisher).publish(KafkaTopics.INVENTORY_COMMANDS, key, CheckoutCommands.RELEASE_RESERVATION, new CheckoutCommands.OrderCommand(id));
        verify(eventPublisher, never()).publish(eq(KafkaTopics.PAYMENT_COMMANDS), anyString(), anyString(), any());
    }

    @Test
    void timeoutWhileAuthorizingAlsoVoidsThePayment() {
        order.stockReserved(PLACED);
        Clock late = Clock.fixed(PLACED.plusSeconds(121), ZoneOffset.UTC);
        when(orderRepository.findForUpdate(id)).thenReturn(Optional.of(order));

        assertThat(new CheckoutProcess(orderRepository, eventPublisher, late, meters).cancelIfOverdue(id)).isTrue();

        verify(eventPublisher).publish(KafkaTopics.PAYMENT_COMMANDS, key, CheckoutCommands.VOID_PAYMENT, new CheckoutCommands.OrderCommand(id));
        verify(eventPublisher).publish(KafkaTopics.INVENTORY_COMMANDS, key, CheckoutCommands.RELEASE_RESERVATION, new CheckoutCommands.OrderCommand(id));
    }

    @Test
    void ordersNotYetDueOrAlreadyPaidDoNotExpire() {
        when(orderRepository.findForUpdate(id)).thenReturn(Optional.of(order));
        assertThat(checkoutProcess.cancelIfOverdue(id)).isFalse();

        order.stockReserved(PLACED);
        order.paymentAuthorized("sim_1", PLACED);
        Clock late = Clock.fixed(PLACED.plusSeconds(600), ZoneOffset.UTC);
        assertThat(new CheckoutProcess(orderRepository, eventPublisher, late, meters).cancelIfOverdue(id)).isFalse();
        verify(eventPublisher, never()).publish(anyString(), anyString(), anyString(), any());
    }

    @Test
    void sweepCancelsEachOverdueOrderAndSurvivesFailures() {
        UUID first = UUID.randomUUID();
        UUID broken = UUID.randomUUID();
        UUID done = UUID.randomUUID();
        CheckoutProcess mockCheckoutProcess = mock(CheckoutProcess.class);
        AppProperties properties = new AppProperties(new AppProperties.Kafka("/t", false, 1, (short) 1),
                new AppProperties.Outbox(Duration.ofSeconds(1), 1, Duration.ofSeconds(1), Duration.ofDays(1)),
                new AppProperties.Consumer(1, Duration.ofMillis(1), Duration.ofMillis(1)),
                new AppProperties.Checkout(Duration.ofMinutes(2), Duration.ofSeconds(15), 50));
        when(orderRepository.findOverdue(OrderStatus.PENDING, NOW, Limit.of(50))).thenReturn(List.of(first, broken, done));
        when(mockCheckoutProcess.cancelIfOverdue(first)).thenReturn(true);
        when(mockCheckoutProcess.cancelIfOverdue(broken)).thenThrow(new IllegalStateException("lock timeout"));
        when(mockCheckoutProcess.cancelIfOverdue(done)).thenReturn(false);

        assertThat(new CheckoutTimeoutJob(orderRepository, mockCheckoutProcess, clock, properties).cancelOverdueCheckouts()).isEqualTo(1);
        verify(mockCheckoutProcess).cancelIfOverdue(done);
    }
}
