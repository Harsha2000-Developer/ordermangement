package com.ecommerce.ordermanagement.controller;

import com.ecommerce.ordermanagement.dto.OrderResponse;
import com.ecommerce.ordermanagement.dto.PageResponse;
import com.ecommerce.ordermanagement.dto.PlaceOrderRequest;
import com.ecommerce.ordermanagement.model.Order;
import com.ecommerce.ordermanagement.security.CurrentUser;
import com.ecommerce.ordermanagement.service.CheckoutService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Checkout and order history.
 *
 * <p>Checkout is asynchronous. {@code PUT /api/v1/orders/{orderId}} with a client-chosen ID
 * accepts the order (202) and the client polls {@code GET /api/v1/orders/{orderId}} until the
 * status is no longer {@code PENDING}. Repeating the PUT is safe: it returns the same order.
 */
@RestController
@RequestMapping(ApiPaths.ORDERS)
@Validated
@Tag(name = "Orders", description = "Checkout and order history")
@RequiredArgsConstructor
public class OrderController {

    private final CheckoutService checkoutService;

    /**
     * Places an order for the caller's cart.
     *
     * @param orderId client-chosen order ID, used to make retries safe
     * @param request the cart revision to buy
     * @param caller the authenticated caller
     * @return 202 for a new order, 200 for a repeated request, with the order and its location
     */
    @PutMapping("/{orderId}")
    @Operation(summary = "Check out the caller's cart",
            description = "Returns 202 with status PENDING; poll the order until it is final.")
    public ResponseEntity<OrderResponse> place(@PathVariable UUID orderId, @Valid @RequestBody PlaceOrderRequest request,
            Authentication caller) {
        var placement = checkoutService.placeOrder(orderId, CurrentUser.id(caller), request.cartRevision());
        var body = OrderResponse.from(placement.order());
        var location = URI.create(ApiPaths.ORDERS + "/" + orderId);
        return placement.created()
                ? ResponseEntity.accepted().location(location).body(body)
                : ResponseEntity.ok().location(location).body(body);
    }

    /**
     * Returns an order of the caller, or any order for an admin.
     *
     * @param orderId the order
     * @param caller the authenticated caller
     * @return the order
     */
    @GetMapping("/{orderId}")
    @Operation(summary = "Get an order (own, or any as admin)")
    public OrderResponse get(@PathVariable UUID orderId, Authentication caller) {
        return OrderResponse.from(checkoutService.getOrder(orderId, CurrentUser.id(caller), CurrentUser.isAdmin(caller)));
    }

    /**
     * Lists orders, newest first: the caller's own, or a given customer's for an admin.
     *
     * @param customerId admin only: whose orders to list
     * @param page zero-based page number
     * @param size page size, 1 to 100
     * @param caller the authenticated caller
     * @return one page of orders
     */
    @GetMapping
    @Operation(summary = "List the caller's orders (or a customer's, as admin)")
    public PageResponse<OrderResponse> list(@RequestParam(required = false) UUID customerId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            Authentication caller) {
        UUID callerId = CurrentUser.id(caller);
        if (customerId != null && !customerId.equals(callerId) && !CurrentUser.isAdmin(caller)) {
            throw new AccessDeniedException("Only admins can list another customer's orders");
        }
        var request = PageRequest.of(page, size, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
        return PageResponse.of(checkoutService.listOrders(customerId == null ? callerId : customerId, request), OrderResponse::from);
    }
}
