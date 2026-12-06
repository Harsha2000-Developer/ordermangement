package com.ecommerce.ordermanagement.persistence;

import com.ecommerce.ordermanagement.domain.Order;
import com.ecommerce.ordermanagement.domain.OrderStatus;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;

/** Orders. */
public interface OrderRepository extends JpaRepository<Order, UUID> {

    /**
     * Loads an order and locks its row until the transaction ends, so saga replies for the same
     * order and the timeout job are applied one at a time.
     *
     * @param id order ID
     * @return the order
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "5000"))
    @Query("select o from Order o where o.id = :id")
    Optional<Order> findForUpdate(UUID id);

    /**
     * Lists a customer's orders.
     *
     * @param customerId the customer
     * @param pageable page and sort
     * @return one page
     */
    Page<Order> findByCustomerId(UUID customerId, Pageable pageable);

    /**
     * Finds the order already placed from a cart revision.
     *
     * @param customerId the customer
     * @param cartRevision the cart revision
     * @return the order, if any
     */
    Optional<Order> findByCustomerIdAndCartRevision(UUID customerId, long cartRevision);

    /**
     * IDs of orders whose saga is still waiting past its deadline.
     *
     * @param status {@link OrderStatus#PENDING}
     * @param now current time
     * @param limit most IDs to return
     * @return order IDs, oldest deadline first
     */
    @Query("select o.id from Order o where o.status = :status and o.deadline < :now order by o.deadline")
    List<UUID> findOverdue(OrderStatus status, Instant now, Limit limit);
}
