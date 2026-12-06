package com.ecommerce.ordermanagement.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.math.BigDecimal;

/**
 * One product in an order, with the name and price it was sold at.
 *
 * @param name product name at checkout
 * @param quantity quantity
 * @param unitPrice unit price in USD at checkout
 */
@Embeddable
public record OrderLine(
        @Column(name = "product_name", nullable = false, length = 160) String name,
        @Column(nullable = false) int quantity,
        @Column(name = "unit_price", nullable = false, precision = 12, scale = 2) BigDecimal unitPrice) {

    /** @return unit price times quantity */
    public BigDecimal lineTotal() {
        return unitPrice.multiply(BigDecimal.valueOf(quantity));
    }
}
