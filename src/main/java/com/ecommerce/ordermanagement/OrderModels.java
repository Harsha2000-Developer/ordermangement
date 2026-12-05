package com.ecommerce.ordermanagement;

import com.ecommerce.ordermanagement.OrderEntity.PaymentMode;
import com.ecommerce.ordermanagement.OrderEntity.Status;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

final class OrderModels {
    private OrderModels() {}

    enum PaymentOutcome { APPROVED, DECLINED }
    enum ReservationStatus { RESERVED, COMMITTED, RELEASED, REJECTED }

    record Checkout(@NotNull UUID userId, @NotNull PaymentMode paymentMode) {}
    record Cart(@NotNull UUID userId, @NotNull UUID revision, @NotNull List<@NotNull @Valid CartLine> items) {}
    record CartLine(@NotNull UUID productId, @Positive @Max(10_000) int quantity) {}
    record Product(@NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal price,
                   @NotNull Boolean active) {}
    record ReservationInput(List<CartLine> items) {}
    record Reservation(@NotNull UUID orderId, @NotNull ReservationStatus status) {}
    record PaymentInput(BigDecimal amount, PaymentMode mode) {}
    record Payment(@NotNull UUID orderId, @NotNull BigDecimal amount, @NotNull PaymentOutcome outcome) {}

    record OrderLine(UUID productId, int quantity, BigDecimal unitPrice) {}
    record Order(UUID id, UUID userId, BigDecimal total, String currency, Status status, List<OrderLine> items) {}
}
