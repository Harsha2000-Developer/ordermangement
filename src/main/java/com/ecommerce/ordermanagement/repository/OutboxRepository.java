package com.ecommerce.ordermanagement.repository;

import com.ecommerce.ordermanagement.model.OutboxMessage;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Access to the outbox table. */
public interface OutboxRepository extends JpaRepository<OutboxMessage, UUID> {

    /**
     * Locks the oldest pending messages. {@code SKIP LOCKED} lets several pods relay in parallel
     * without publishing the same message twice.
     *
     * @param limit maximum rows to lock
     * @return pending messages, oldest first
     */
    @Query(value = """
            select * from outbox_messages
            where published_at is null
            order by created_at, id
            limit :limit
            for update skip locked
            """, nativeQuery = true)
    List<OutboxMessage> lockPending(@Param("limit") int limit);

    /**
     * Deletes messages published before a cutoff.
     *
     * @param cutoff delete messages published before this time
     * @return number of rows deleted
     */
    @Modifying
    @Query("delete from OutboxMessage m where m.publishedAt < :cutoff")
    int deletePublishedBefore(@Param("cutoff") Instant cutoff);

    /**
     * Counts messages not yet published; exported as a gauge so a stuck relay raises an alert.
     *
     * @return pending message count
     */
    long countByPublishedAtIsNull();
}
