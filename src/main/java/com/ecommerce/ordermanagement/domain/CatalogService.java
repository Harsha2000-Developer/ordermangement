package com.ecommerce.ordermanagement.domain;

import com.ecommerce.ordermanagement.persistence.KnownCartRepository;
import com.ecommerce.ordermanagement.persistence.KnownProductRepository;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Keeps this service's copies of carts and products current from their snapshot events. */
@Service
public class CatalogService {

    private final KnownCartRepository carts;
    private final KnownProductRepository products;

    /**
     * Creates the service.
     *
     * @param carts cart copies
     * @param products product copies
     */
    public CatalogService(KnownCartRepository carts, KnownProductRepository products) {
        this.carts = carts;
        this.products = products;
    }

    /**
     * Applies a cart snapshot; older revisions are ignored.
     *
     * @param userId the owner
     * @param revision snapshot revision
     * @param items products and quantities
     */
    @Transactional
    public void applyCart(UUID userId, long revision, Map<UUID, Integer> items) {
        carts.findById(userId).ifPresentOrElse(cart -> cart.apply(revision, items),
                () -> carts.save(new KnownCart(userId, revision, items)));
    }

    /**
     * Applies a product snapshot; older revisions are ignored.
     *
     * @param productId product ID
     * @param name display name
     * @param price unit price
     * @param active whether it is on sale
     * @param revision snapshot revision
     */
    @Transactional
    public void applyProduct(UUID productId, String name, BigDecimal price, boolean active, long revision) {
        products.findById(productId).ifPresentOrElse(product -> product.apply(name, price, active, revision),
                () -> products.save(new KnownProduct(productId, name, price, active, revision)));
    }
}
