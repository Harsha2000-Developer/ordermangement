package com.ecommerce.ordermanagement.repository;

import com.ecommerce.ordermanagement.model.ProcessedEvent;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Storage for consumed event IDs. */
public interface ProcessedEventRepository extends JpaRepository<ProcessedEvent, UUID> {

    /**
     * Records an event ID unless it is already there.
     *
     * @param id event ID
     * @param type event type
     * @param now current time
     * @return 1 the first time, 0 for a duplicate
     */
    @Modifying
    @Query(value = """
            insert into processed_events (event_id, event_type, processed_at)
            values (:id, :type, :now) on conflict (event_id) do nothing""", nativeQuery = true)
    int insertIfAbsent(@Param("id") UUID id, @Param("type") String type, @Param("now") Instant now);

    /**
     * Deletes old entries. Kafka keeps messages for 7 days, so older IDs can no longer be redelivered.
     *
     * @param cutoff delete entries processed before this time
     * @return number deleted
     */
    @Modifying
    @Query("delete from ProcessedEvent event where event.processedAt < :cutoff")
    int deleteProcessedBefore(@Param("cutoff") Instant cutoff);
}
