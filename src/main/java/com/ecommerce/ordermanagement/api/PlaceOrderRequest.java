package com.ecommerce.ordermanagement.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

/**
 * Body of a checkout request.
 *
 * @param cartRevision the revision of the caller's cart to buy, from {@code GET /api/v1/carts/me};
 *     naming it means the customer pays for exactly what they saw
 */
@Schema(name = "PlaceOrder")
public record PlaceOrderRequest(@NotNull @PositiveOrZero Long cartRevision) {}
