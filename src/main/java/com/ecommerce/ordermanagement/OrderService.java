package com.ecommerce.ordermanagement;

import com.ecommerce.ordermanagement.OrderEntity.OrderItem;
import com.ecommerce.ordermanagement.OrderEntity.Status;
import com.ecommerce.ordermanagement.OrderModels.Cart;
import com.ecommerce.ordermanagement.OrderModels.CartLine;
import com.ecommerce.ordermanagement.OrderModels.Checkout;
import com.ecommerce.ordermanagement.OrderModels.Order;
import com.ecommerce.ordermanagement.OrderModels.OrderLine;
import com.ecommerce.ordermanagement.OrderModels.Payment;
import com.ecommerce.ordermanagement.OrderModels.PaymentInput;
import com.ecommerce.ordermanagement.OrderModels.PaymentOutcome;
import com.ecommerce.ordermanagement.OrderModels.Product;
import com.ecommerce.ordermanagement.OrderModels.Reservation;
import com.ecommerce.ordermanagement.OrderModels.ReservationInput;
import com.ecommerce.ordermanagement.OrderModels.ReservationStatus;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
class OrderService {
    private final OrderRepository repository;
    private final TransactionTemplate transactions;
    private final ServiceClient carts;
    private final ServiceClient products;
    private final ServiceClient inventory;
    private final ServiceClient payments;

    OrderService(OrderRepository repository, TransactionTemplate transactions, Validator validator,
                  @Value("${services.cart}") String cartUrl,
                  @Value("${services.products}") String productsUrl,
                  @Value("${services.inventory}") String inventoryUrl,
                  @Value("${services.payments}") String paymentsUrl) {
        this.repository = repository;
        this.transactions = transactions;
        carts = new ServiceClient("cart", cartUrl, validator);
        products = new ServiceClient("products", productsUrl, validator);
        inventory = new ServiceClient("inventory", inventoryUrl, validator);
        payments = new ServiceClient("payments", paymentsUrl, validator);
    }

    Order checkout(UUID orderId, Checkout input) {
        if (!repository.existsById(orderId)) {
            try {
                prepare(orderId, input);
            } catch (ResponseStatusException exception) {
                // Another attempt may have cleared the cart after the initial lookup.
                if (!repository.existsById(orderId)) {
                    throw exception;
                }
            }
        }
        return transactions.execute(transaction -> finish(orderId, input));
    }

    @Transactional(readOnly = true)
    Order get(UUID orderId) {
        return repository.findById(orderId)
                .map(order -> view(order, lines(order)))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"));
    }

    @Transactional(readOnly = true)
    List<Order> list(UUID userId) {
        return repository.findByUserIdOrderById(userId).stream()
                .map(order -> view(order, lines(order))).toList();
    }

    private void prepare(UUID orderId, Checkout input) {
        Cart cart = carts.get(Cart.class, "/carts/{id}", input.userId());
        if (!input.userId().equals(cart.userId())) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Cart service returned a different user");
        }
        if (cart.items().isEmpty() || cart.items().size() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Checkout requires 1 to 100 unique items");
        }

        Map<UUID, OrderItem> lines = new HashMap<>();
        BigDecimal total = BigDecimal.ZERO;
        for (CartLine item : cart.items()) {
            Product product = products.get(Product.class, "/products/{id}", item.productId());
            if (!product.active()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Cart contains an inactive product");
            }
            if (lines.putIfAbsent(item.productId(), new OrderItem(item.quantity(), product.price())) != null) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Cart service returned duplicate items");
            }
            total = total.add(product.price().multiply(BigDecimal.valueOf(item.quantity())));
        }
        try {
            repository.saveAndFlush(new OrderEntity(orderId, input.userId(), cart.revision(), total,
                    input.paymentMode(), lines));
        } catch (DataIntegrityViolationException exception) {
            if (repository.existsById(orderId)) {
                return;
            }
            if (repository.existsByUserIdAndClaimedCartRevision(input.userId(), cart.revision())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "This cart already has a checkout", exception);
            }
            throw exception;
        }
    }

    private Order finish(UUID id, Checkout input) {
        OrderEntity order = repository.findLocked(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"));
        if (!order.userId().equals(input.userId()) || order.paymentMode() != input.paymentMode()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Order ID already belongs to a different checkout");
        }

        List<OrderLine> lines = lines(order);
        if (order.status() != Status.PENDING) {
            return view(order, lines);
        }

        // Each downstream write uses the order ID so a retry can finish after a lost response.
        List<CartLine> quantities = lines.stream().map(line -> new CartLine(line.productId(), line.quantity())).toList();
        Reservation reservation = inventory.put(Reservation.class, "/reservations/{id}",
                new ReservationInput(quantities), id);
        if (!id.equals(reservation.orderId())) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Inventory service returned a different order");
        }
        Status result;
        if (reservation.status() == ReservationStatus.REJECTED) {
            result = Status.OUT_OF_STOCK;
        } else {
            Payment payment = payments.put(Payment.class, "/payments/{id}",
                    new PaymentInput(order.total(), order.paymentMode()), id);
            PaymentOutcome expected = order.paymentMode() == OrderEntity.PaymentMode.APPROVE
                    ? PaymentOutcome.APPROVED : PaymentOutcome.DECLINED;
            if (!id.equals(payment.orderId()) || order.total().compareTo(payment.amount()) != 0
                    || payment.outcome() != expected) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Payment service returned different payment terms");
            }
            if (payment.outcome() == PaymentOutcome.APPROVED) {
                inventory.put("/reservations/{id}/commit", id);
                carts.delete("/carts/{id}/snapshots/{revision}", order.userId(), order.cartRevision());
                result = Status.CONFIRMED;
            } else {
                inventory.put("/reservations/{id}/release", id);
                result = Status.PAYMENT_DECLINED;
            }
        }

        order.finish(result);
        return view(order, lines);
    }

    private Order view(OrderEntity order, List<OrderLine> lines) {
        return new Order(order.getId(), order.userId(), order.total(), "USD", order.status(), lines);
    }

    private List<OrderLine> lines(OrderEntity order) {
        return order.items().entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.comparing(UUID::toString)))
                .map(entry -> new OrderLine(entry.getKey(), entry.getValue().quantity(), entry.getValue().unitPrice()))
                .toList();
    }
}
