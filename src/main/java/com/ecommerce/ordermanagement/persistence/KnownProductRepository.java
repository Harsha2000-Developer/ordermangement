package com.ecommerce.ordermanagement.persistence;

import com.ecommerce.ordermanagement.domain.KnownProduct;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Product copies, from {@code products.v1}. */
public interface KnownProductRepository extends JpaRepository<KnownProduct, UUID> {}
