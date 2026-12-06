package com.ecommerce.ordermanagement.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ecommerce.ordermanagement.config.AppProperties;
import com.ecommerce.ordermanagement.events.OutboxWriter;
import com.ecommerce.ordermanagement.events.SagaCommands;
import com.ecommerce.ordermanagement.events.Topics;
import com.ecommerce.ordermanagement.persistence.KnownCartRepository;
import com.ecommerce.ordermanagement.persistence.KnownProductRepository;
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
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

class CheckoutServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-05T12:00:00Z");
    private static final UUID ORDER = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID LAMP = UUID.randomUUID();
    private static final UUID DESK = UUID.randomUUID();

    private final OrderRepository orders = mock(OrderRepository.class);
    private final KnownCartRepository carts = mock(KnownCartRepository.class);
    private final KnownProductRepository products = mock(KnownProductRepository.class);
    private final OutboxWriter outbox = mock(OutboxWriter.class);
    private final AppProperties properties = new AppProperties(
            new AppProperties.Kafka("/test", false, 1, (short) 1),
            new AppProperties.Outbox(Duration.ofMillis(100), 10, Duration.ofSeconds(1), Duration.ofDays(7)),
            new AppProperties.Consumer(1, Duration.ofMillis(100), Duration.ofMillis(200)),
            new AppProperties.Checkout(Duration.ofMinutes(2), Duration.ofSeconds(15), 100));
    private final CheckoutService checkout = new CheckoutService(orders, carts, products, outbox,
            Clock.fixed(NOW, ZoneOffset.UTC), properties, new SimpleMeterRegistry());

    @Test
    void placesAPricedOrderAndAsksInventoryForStock() {
        when(orders.findById(ORDER)).thenReturn(Optional.empty());
        when(orders.findByCustomerIdAndCartRevision(USER, 5)).thenReturn(Optional.empty());
        when(carts.findById(USER)).thenReturn(Optional.of(new KnownCart(USER, 5, Map.of(LAMP, 2, DESK, 1))));
        when(products.findById(LAMP)).thenReturn(Optional.of(new KnownProduct(LAMP, "Lamp", new BigDecimal("24.99"), true, 1)));
        when(products.findById(DESK)).thenReturn(Optional.of(new KnownProduct(DESK, "Desk", new BigDecimal("100.00"), true, 1)));

        CheckoutService.Placement placement = checkout.place(ORDER, USER, 5);

        assertThat(placement.created()).isTrue();
        Order order = placement.order();
        assertThat(order.getTotal()).isEqualByComparingTo("149.98");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(order.getDeadline()).isEqualTo(NOW.plus(Duration.ofMinutes(2)));
        assertThat(order.getLines().get(LAMP).name()).isEqualTo("Lamp");
        verify(orders).saveAndFlush(order);
        ArgumentCaptor<Object> command = ArgumentCaptor.forClass(Object.class);
        verify(outbox).append(eq(Topics.INVENTORY_COMMANDS), eq(ORDER.toString()), eq(SagaCommands.RESERVE_STOCK),
                command.capture());
        assertThat(((SagaCommands.ReserveStock) command.getValue()).items())
                .containsExactlyInAnyOrder(new SagaCommands.Item(LAMP, 2), new SagaCommands.Item(DESK, 1));
    }

    @Test
    void repeatingTheRequestReturnsTheSameOrder() {
        Order existing = new Order(ORDER, USER, 5, Map.of(LAMP, new OrderLine("Lamp", 1, BigDecimal.TEN)), NOW, NOW);
        when(orders.findById(ORDER)).thenReturn(Optional.of(existing));

        CheckoutService.Placement placement = checkout.place(ORDER, USER, 5);

        assertThat(placement.created()).isFalse();
        assertThat(placement.order()).isSameAs(existing);
        verify(outbox, never()).append(anyString(), anyString(), anyString(), any());
        assertConflict(() -> checkout.place(ORDER, USER, 6), "ORDER_ID_IN_USE");
        assertConflict(() -> checkout.place(ORDER, UUID.randomUUID(), 5), "ORDER_ID_IN_USE");
    }

    @Test
    void aCartRevisionCanBeBoughtOnce() {
        when(orders.findById(ORDER)).thenReturn(Optional.empty());
        when(orders.findByCustomerIdAndCartRevision(USER, 5)).thenReturn(Optional.of(OrderTest.order()));

        assertConflict(() -> checkout.place(ORDER, USER, 5), "CART_ALREADY_ORDERED");
    }

    @Test
    void theCartCopyMustMatchTheRequestedRevision() {
        when(orders.findById(ORDER)).thenReturn(Optional.empty());
        when(orders.findByCustomerIdAndCartRevision(any(), any(Long.class))).thenReturn(Optional.empty());

        when(carts.findById(USER)).thenReturn(Optional.empty());
        assertConflict(() -> checkout.place(ORDER, USER, 0), "CART_NOT_SYNCED");

        when(carts.findById(USER)).thenReturn(Optional.of(new KnownCart(USER, 4, Map.of(LAMP, 1))));
        assertConflict(() -> checkout.place(ORDER, USER, 5), "CART_NOT_SYNCED");
        assertConflict(() -> checkout.place(ORDER, USER, 3), "CART_CHANGED");

        when(carts.findById(USER)).thenReturn(Optional.of(new KnownCart(USER, 5, Map.of())));
        assertConflict(() -> checkout.place(ORDER, USER, 5), "CART_EMPTY");
    }

    @Test
    void inactiveOrUnknownProductsBlockCheckout() {
        when(orders.findById(ORDER)).thenReturn(Optional.empty());
        when(orders.findByCustomerIdAndCartRevision(USER, 5)).thenReturn(Optional.empty());
        when(carts.findById(USER)).thenReturn(Optional.of(new KnownCart(USER, 5, Map.of(LAMP, 1, DESK, 1))));
        when(products.findById(LAMP)).thenReturn(Optional.of(new KnownProduct(LAMP, "Lamp", BigDecimal.TEN, false, 1)));
        when(products.findById(DESK)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> checkout.place(ORDER, USER, 5))
                .isInstanceOfSatisfying(ConflictException.class, conflict -> {
                    assertThat(conflict.code()).isEqualTo("PRODUCT_UNAVAILABLE");
                    assertThat(conflict.getMessage()).contains(LAMP.toString(), DESK.toString());
                });
    }

    @Test
    void aConcurrentDuplicateIsAConflictToRetry() {
        when(orders.findById(ORDER)).thenReturn(Optional.empty());
        when(orders.findByCustomerIdAndCartRevision(USER, 5)).thenReturn(Optional.empty());
        when(carts.findById(USER)).thenReturn(Optional.of(new KnownCart(USER, 5, Map.of(LAMP, 1))));
        when(products.findById(LAMP)).thenReturn(Optional.of(new KnownProduct(LAMP, "Lamp", BigDecimal.TEN, true, 1)));
        when(orders.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate key"));

        assertConflict(() -> checkout.place(ORDER, USER, 5), "CONCURRENT_CHECKOUT");
        verify(outbox, never()).append(anyString(), anyString(), anyString(), any());
    }

    @Test
    void customersSeeOnlyTheirOwnOrdersAndAdminsSeeAll() {
        Order order = new Order(ORDER, USER, 5, Map.of(LAMP, new OrderLine("Lamp", 1, BigDecimal.TEN)), NOW, NOW);
        when(orders.findById(ORDER)).thenReturn(Optional.of(order));

        assertThat(checkout.get(ORDER, USER, false)).isSameAs(order);
        assertThat(checkout.get(ORDER, UUID.randomUUID(), true)).isSameAs(order);
        assertThatThrownBy(() -> checkout.get(ORDER, UUID.randomUUID(), false))
                .isInstanceOfSatisfying(NotFoundException.class, notFound -> assertThat(notFound.code()).isEqualTo("ORDER_NOT_FOUND"));

        Page<Order> page = new PageImpl<>(List.of(order));
        when(orders.findByCustomerId(USER, Pageable.unpaged())).thenReturn(page);
        assertThat(checkout.list(USER, Pageable.unpaged())).isSameAs(page);
    }

    private static void assertConflict(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ConflictException.class,
                conflict -> assertThat(conflict.code()).isEqualTo(code));
    }
}
