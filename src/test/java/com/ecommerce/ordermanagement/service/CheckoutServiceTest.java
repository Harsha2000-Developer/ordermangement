package com.ecommerce.ordermanagement.service;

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
import com.ecommerce.ordermanagement.event.KafkaTopics;
import com.ecommerce.ordermanagement.event.outgoing.CheckoutCommands;
import com.ecommerce.ordermanagement.event.outgoing.EventPublisher;
import com.ecommerce.ordermanagement.exception.ConflictException;
import com.ecommerce.ordermanagement.exception.NotFoundException;
import com.ecommerce.ordermanagement.model.CartCopy;
import com.ecommerce.ordermanagement.model.Order;
import com.ecommerce.ordermanagement.model.OrderLine;
import com.ecommerce.ordermanagement.model.OrderStatus;
import com.ecommerce.ordermanagement.model.OrderTest;
import com.ecommerce.ordermanagement.model.ProductCopy;
import com.ecommerce.ordermanagement.repository.CartCopyRepository;
import com.ecommerce.ordermanagement.repository.OrderRepository;
import com.ecommerce.ordermanagement.repository.ProductCopyRepository;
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

    private final OrderRepository orderRepository = mock(OrderRepository.class);
    private final CartCopyRepository cartCopyRepository = mock(CartCopyRepository.class);
    private final ProductCopyRepository productCopyRepository = mock(ProductCopyRepository.class);
    private final EventPublisher eventPublisher = mock(EventPublisher.class);
    private final AppProperties properties = new AppProperties(
            new AppProperties.Kafka("/test", false, 1, (short) 1),
            new AppProperties.Outbox(Duration.ofMillis(100), 10, Duration.ofSeconds(1), Duration.ofDays(7)),
            new AppProperties.Consumer(1, Duration.ofMillis(100), Duration.ofMillis(200)),
            new AppProperties.Checkout(Duration.ofMinutes(2), Duration.ofSeconds(15), 100));
    private final CheckoutService checkoutService = new CheckoutService(orderRepository, cartCopyRepository, productCopyRepository, eventPublisher,
            Clock.fixed(NOW, ZoneOffset.UTC), properties, new SimpleMeterRegistry());

    @Test
    void placesAPricedOrderAndAsksInventoryForStock() {
        when(orderRepository.findById(ORDER)).thenReturn(Optional.empty());
        when(orderRepository.findByCustomerIdAndCartRevision(USER, 5)).thenReturn(Optional.empty());
        when(cartCopyRepository.findById(USER)).thenReturn(Optional.of(new CartCopy(USER, 5, Map.of(LAMP, 2, DESK, 1))));
        when(productCopyRepository.findById(LAMP)).thenReturn(Optional.of(new ProductCopy(LAMP, "Lamp", new BigDecimal("24.99"), true, 1)));
        when(productCopyRepository.findById(DESK)).thenReturn(Optional.of(new ProductCopy(DESK, "Desk", new BigDecimal("100.00"), true, 1)));

        CheckoutService.Placement placement = checkoutService.placeOrder(ORDER, USER, 5);

        assertThat(placement.created()).isTrue();
        Order order = placement.order();
        assertThat(order.getTotal()).isEqualByComparingTo("149.98");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(order.getDeadline()).isEqualTo(NOW.plus(Duration.ofMinutes(2)));
        assertThat(order.getLines().get(LAMP).name()).isEqualTo("Lamp");
        verify(orderRepository).saveAndFlush(order);
        ArgumentCaptor<Object> command = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publish(eq(KafkaTopics.INVENTORY_COMMANDS), eq(ORDER.toString()), eq(CheckoutCommands.RESERVE_STOCK),
                command.capture());
        assertThat(((CheckoutCommands.ReserveStock) command.getValue()).items())
                .containsExactlyInAnyOrder(new CheckoutCommands.Item(LAMP, 2), new CheckoutCommands.Item(DESK, 1));
    }

    @Test
    void repeatingTheRequestReturnsTheSameOrder() {
        Order existing = new Order(ORDER, USER, 5, Map.of(LAMP, new OrderLine("Lamp", 1, BigDecimal.TEN)), NOW, NOW);
        when(orderRepository.findById(ORDER)).thenReturn(Optional.of(existing));

        CheckoutService.Placement placement = checkoutService.placeOrder(ORDER, USER, 5);

        assertThat(placement.created()).isFalse();
        assertThat(placement.order()).isSameAs(existing);
        verify(eventPublisher, never()).publish(anyString(), anyString(), anyString(), any());
        assertConflict(() -> checkoutService.placeOrder(ORDER, USER, 6), "ORDER_ID_IN_USE");
        assertConflict(() -> checkoutService.placeOrder(ORDER, UUID.randomUUID(), 5), "ORDER_ID_IN_USE");
    }

    @Test
    void aCartRevisionCanBeBoughtOnce() {
        when(orderRepository.findById(ORDER)).thenReturn(Optional.empty());
        when(orderRepository.findByCustomerIdAndCartRevision(USER, 5)).thenReturn(Optional.of(OrderTest.order()));

        assertConflict(() -> checkoutService.placeOrder(ORDER, USER, 5), "CART_ALREADY_ORDERED");
    }

    @Test
    void theCartCopyMustMatchTheRequestedRevision() {
        when(orderRepository.findById(ORDER)).thenReturn(Optional.empty());
        when(orderRepository.findByCustomerIdAndCartRevision(any(), any(Long.class))).thenReturn(Optional.empty());

        when(cartCopyRepository.findById(USER)).thenReturn(Optional.empty());
        assertConflict(() -> checkoutService.placeOrder(ORDER, USER, 0), "CART_NOT_SYNCED");

        when(cartCopyRepository.findById(USER)).thenReturn(Optional.of(new CartCopy(USER, 4, Map.of(LAMP, 1))));
        assertConflict(() -> checkoutService.placeOrder(ORDER, USER, 5), "CART_NOT_SYNCED");
        assertConflict(() -> checkoutService.placeOrder(ORDER, USER, 3), "CART_CHANGED");

        when(cartCopyRepository.findById(USER)).thenReturn(Optional.of(new CartCopy(USER, 5, Map.of())));
        assertConflict(() -> checkoutService.placeOrder(ORDER, USER, 5), "CART_EMPTY");
    }

    @Test
    void inactiveOrUnknownProductsBlockCheckout() {
        when(orderRepository.findById(ORDER)).thenReturn(Optional.empty());
        when(orderRepository.findByCustomerIdAndCartRevision(USER, 5)).thenReturn(Optional.empty());
        when(cartCopyRepository.findById(USER)).thenReturn(Optional.of(new CartCopy(USER, 5, Map.of(LAMP, 1, DESK, 1))));
        when(productCopyRepository.findById(LAMP)).thenReturn(Optional.of(new ProductCopy(LAMP, "Lamp", BigDecimal.TEN, false, 1)));
        when(productCopyRepository.findById(DESK)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> checkoutService.placeOrder(ORDER, USER, 5))
                .isInstanceOfSatisfying(ConflictException.class, conflict -> {
                    assertThat(conflict.code()).isEqualTo("PRODUCT_UNAVAILABLE");
                    assertThat(conflict.getMessage()).contains(LAMP.toString(), DESK.toString());
                });
    }

    @Test
    void aConcurrentDuplicateIsAConflictToRetry() {
        when(orderRepository.findById(ORDER)).thenReturn(Optional.empty());
        when(orderRepository.findByCustomerIdAndCartRevision(USER, 5)).thenReturn(Optional.empty());
        when(cartCopyRepository.findById(USER)).thenReturn(Optional.of(new CartCopy(USER, 5, Map.of(LAMP, 1))));
        when(productCopyRepository.findById(LAMP)).thenReturn(Optional.of(new ProductCopy(LAMP, "Lamp", BigDecimal.TEN, true, 1)));
        when(orderRepository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate key"));

        assertConflict(() -> checkoutService.placeOrder(ORDER, USER, 5), "CONCURRENT_CHECKOUT");
        verify(eventPublisher, never()).publish(anyString(), anyString(), anyString(), any());
    }

    @Test
    void customersSeeOnlyTheirOwnOrdersAndAdminsSeeAll() {
        Order order = new Order(ORDER, USER, 5, Map.of(LAMP, new OrderLine("Lamp", 1, BigDecimal.TEN)), NOW, NOW);
        when(orderRepository.findById(ORDER)).thenReturn(Optional.of(order));

        assertThat(checkoutService.getOrder(ORDER, USER, false)).isSameAs(order);
        assertThat(checkoutService.getOrder(ORDER, UUID.randomUUID(), true)).isSameAs(order);
        assertThatThrownBy(() -> checkoutService.getOrder(ORDER, UUID.randomUUID(), false))
                .isInstanceOfSatisfying(NotFoundException.class, notFound -> assertThat(notFound.code()).isEqualTo("ORDER_NOT_FOUND"));

        Page<Order> page = new PageImpl<>(List.of(order));
        when(orderRepository.findByCustomerId(USER, Pageable.unpaged())).thenReturn(page);
        assertThat(checkoutService.listOrders(USER, Pageable.unpaged())).isSameAs(page);
    }

    private static void assertConflict(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ConflictException.class,
                conflict -> assertThat(conflict.code()).isEqualTo(code));
    }
}
