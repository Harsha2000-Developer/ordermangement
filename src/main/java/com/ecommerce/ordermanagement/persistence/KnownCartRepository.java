package com.ecommerce.ordermanagement.persistence;

import com.ecommerce.ordermanagement.domain.KnownCart;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Cart copies, from {@code carts.v1}. */
public interface KnownCartRepository extends JpaRepository<KnownCart, UUID> {}
