package com.ecommerce.ordermanagement.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

public class OrderTest {

    private static final Instant NOW = Instant.parse("2026-12-05T12:00:00Z");

    @Test
    void newOrderTotalsItsLinesAndWaitsForStock() {
        Order order = new Order(UUID.randomUUID(), UUID.randomUUID(), 3, Map.of(
                UUID.randomUUID(), new OrderLine("Lamp", 2, new BigDecimal("24.99")),
                UUID.randomUUID(), new OrderLine("Desk", 1, new BigDecimal("100.00"))), NOW, NOW.plusSeconds(120));

        assertThat(order.getTotal()).isEqualByComparingTo("149.98");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(order.isAt(CheckoutStep.RESERVING_STOCK)).isTrue();
        assertThat(order.getDeadline()).isEqualTo(NOW.plusSeconds(120));
    }

    @Test
    void happyPathClearsTheDeadlineOncePaid() {
        Order order = order();
        order.stockReserved(NOW);
        assertThat(order.getStep()).isEqualTo(CheckoutStep.AUTHORIZING_PAYMENT);
        order.paymentAuthorized("sim_1", NOW);
        assertThat(order.getDeadline()).isNull();
        assertThat(order.getPaymentId()).isEqualTo("sim_1");
        order.confirm(NOW.plusSeconds(1));

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(order.getStatus().isFinal()).isTrue();
        assertThat(order.getStep()).isEqualTo(CheckoutStep.DONE);
        assertThat(order.getUpdatedAt()).isEqualTo(NOW.plusSeconds(1));
    }

    @Test
    void failureKeepsTheReasonAndRejectsNonFailureStatuses() {
        Order order = order();
        assertThatThrownBy(() -> order.fail(OrderStatus.CONFIRMED, "x", NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> order.fail(OrderStatus.PENDING, "x", NOW)).isInstanceOf(IllegalArgumentException.class);

        order.fail(OrderStatus.OUT_OF_STOCK, "OUT_OF_STOCK", NOW);
        assertThat(order.getFailureReason()).isEqualTo("OUT_OF_STOCK");
        assertThat(order.getDeadline()).isNull();
    }

    @Test
    void cartCopyKeepsTheHighestRevision() {
        UUID product = UUID.randomUUID();
        CartCopy cart = new CartCopy(UUID.randomUUID(), 2, Map.of(product, 1));
        assertThat(cart.apply(1, Map.of())).isFalse();
        assertThat(cart.apply(3, Map.of(product, 5))).isTrue();
        assertThat(cart.getItems()).containsEntry(product, 5);
        assertThat(cart.getRevision()).isEqualTo(3);
    }

    public static Order order() {
        return new Order(UUID.randomUUID(), UUID.randomUUID(), 1,
                Map.of(UUID.randomUUID(), new OrderLine("Lamp", 1, new BigDecimal("10.00"))), NOW, NOW.plusSeconds(120));
    }
}
