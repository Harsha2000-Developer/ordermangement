package com.ecommerce.ordermanagement.service;

import com.ecommerce.ordermanagement.model.CartCopy;
import com.ecommerce.ordermanagement.model.ProductCopy;
import com.ecommerce.ordermanagement.repository.CartCopyRepository;
import com.ecommerce.ordermanagement.repository.ProductCopyRepository;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Keeps this service's copies of carts and products current from their snapshot events. */
@Slf4j
@Service
@RequiredArgsConstructor
public class CartAndProductCopyService {

    private final CartCopyRepository cartCopyRepository;
    private final ProductCopyRepository productCopyRepository;

    /**
     * Applies a cart snapshot; older revisions are ignored.
     *
     * @param userId the owner
     * @param revision snapshot revision
     * @param items products and quantities
     */
    @Transactional
    public void saveCartCopy(UUID userId, long revision, Map<UUID, Integer> items) {
        cartCopyRepository.findById(userId).ifPresentOrElse(cart -> cart.apply(revision, items),
                () -> cartCopyRepository.save(new CartCopy(userId, revision, items)));
        log.debug("Saved local copy of the cart of user {} (revision {})", userId, revision);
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
    public void saveProductCopy(UUID productId, String name, BigDecimal price, boolean active, long revision) {
        productCopyRepository.findById(productId).ifPresentOrElse(product -> product.apply(name, price, active, revision),
                () -> productCopyRepository.save(new ProductCopy(productId, name, price, active, revision)));
        log.debug("Saved local copy of product {} (revision {})", productId, revision);
    }
}
