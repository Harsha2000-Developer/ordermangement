package com.ecommerce.ordermanagement.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;

/** This service's copy of a catalog product, built from {@code products.v1} snapshots. */
@Entity
@Table(name = "known_products")
public class KnownProduct {

    @Id
    @Column(name = "product_id")
    private UUID productId;

    @Column(nullable = false, length = 160)
    private String name;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal price;

    @Column(nullable = false)
    private boolean active;

    @Column(nullable = false)
    private long revision;

    /** Required by JPA. */
    protected KnownProduct() {}

    /**
     * Creates the copy.
     *
     * @param productId product ID
     * @param name display name
     * @param price unit price in USD
     * @param active whether it is on sale
     * @param revision snapshot revision
     */
    public KnownProduct(UUID productId, String name, BigDecimal price, boolean active, long revision) {
        this.productId = productId;
        this.name = name;
        this.price = price;
        this.active = active;
        this.revision = revision;
    }

    /**
     * Applies a newer snapshot; older ones are ignored.
     *
     * @param name display name
     * @param price unit price
     * @param active whether it is on sale
     * @param revision snapshot revision
     * @return whether it was applied
     */
    public boolean apply(String name, BigDecimal price, boolean active, long revision) {
        if (revision <= this.revision) {
            return false;
        }
        this.name = name;
        this.price = price;
        this.active = active;
        this.revision = revision;
        return true;
    }

    /** @return the product ID */
    public UUID getProductId() {
        return productId;
    }

    /** @return the display name */
    public String getName() {
        return name;
    }

    /** @return the unit price in USD */
    public BigDecimal getPrice() {
        return price;
    }

    /** @return whether it is on sale */
    public boolean isActive() {
        return active;
    }

    /** @return the latest applied revision */
    public long getRevision() {
        return revision;
    }
}
