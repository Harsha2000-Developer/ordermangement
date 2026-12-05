package com.ecommerce.ordermanagement;

import com.ecommerce.ordermanagement.OrderModels.Checkout;
import com.ecommerce.ordermanagement.OrderModels.Order;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/orders")
class OrderController {
    private final OrderService service;

    OrderController(OrderService service) {
        this.service = service;
    }

    @PutMapping("/{orderId}")
    Order checkout(@PathVariable UUID orderId, @Valid @RequestBody Checkout input) {
        return service.checkout(orderId, input);
    }

    @GetMapping("/{orderId}")
    Order get(@PathVariable UUID orderId) {
        return service.get(orderId);
    }

    @GetMapping
    List<Order> list(@RequestParam UUID userId) {
        return service.list(userId);
    }
}
