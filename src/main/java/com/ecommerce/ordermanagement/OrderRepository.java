package com.ecommerce.ordermanagement;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface OrderRepository extends JpaRepository<OrderEntity, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select entity from OrderEntity entity where entity.id = :id")
    Optional<OrderEntity> findLocked(@Param("id") UUID id);

    List<OrderEntity> findByUserIdOrderById(UUID userId);

    boolean existsByUserIdAndClaimedCartRevision(UUID userId, UUID claimedCartRevision);
}
