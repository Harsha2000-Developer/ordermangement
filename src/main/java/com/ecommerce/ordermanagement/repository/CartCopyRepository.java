package com.ecommerce.ordermanagement.repository;

import com.ecommerce.ordermanagement.model.CartCopy;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** Cart copies, from {@code carts.v1}. */
public interface CartCopyRepository extends JpaRepository<CartCopy, UUID> {}
