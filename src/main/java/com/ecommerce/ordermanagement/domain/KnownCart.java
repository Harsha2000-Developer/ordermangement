package com.ecommerce.ordermanagement.domain;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.Table;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;

/**
 * This service's copy of a customer's cart, built from {@code carts.v1} snapshots. Checkout buys
 * exactly the revision the customer names, so the copy must have caught up with it.
 */
@Entity
@Table(name = "known_carts")
public class KnownCart {

    @Id
    @Column(name = "user_id")
    private UUID userId;

    @Column(nullable = false)
    private long revision;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "known_cart_items", joinColumns = @JoinColumn(name = "user_id"))
    @MapKeyColumn(name = "product_id")
    @Column(name = "quantity", nullable = false)
    private Map<UUID, Integer> items = new TreeMap<>();

    /** Required by JPA. */
    protected KnownCart() {}

    /**
     * Creates the copy.
     *
     * @param userId the owner
     * @param revision snapshot revision
     * @param items products and quantities
     */
    public KnownCart(UUID userId, long revision, Map<UUID, Integer> items) {
        this.userId = userId;
        this.revision = revision;
        this.items = new TreeMap<>(items);
    }

    /**
     * Applies a newer snapshot; older ones are ignored.
     *
     * @param revision snapshot revision
     * @param items products and quantities
     * @return whether it was applied
     */
    public boolean apply(long revision, Map<UUID, Integer> items) {
        if (revision <= this.revision) {
            return false;
        }
        this.revision = revision;
        this.items.clear();
        this.items.putAll(items);
        return true;
    }

    /** @return the owner */
    public UUID getUserId() {
        return userId;
    }

    /** @return the latest applied revision */
    public long getRevision() {
        return revision;
    }

    /** @return products and quantities ordered by product ID */
    public SortedMap<UUID, Integer> getItems() {
        return new TreeMap<>(items);
    }
}
