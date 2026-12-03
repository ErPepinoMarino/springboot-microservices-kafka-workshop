package com.workshop.inventory.domain;

import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, Long> {

    long countByProcessedAtIsNullAndFailedAtIsNull();

    long countByFailedAtIsNotNull();

    @Query("""
            select event
            from OutboxEvent event
            where event.processedAt is null
              and event.failedAt is null
              and event.nextAttemptAt <= :now
            order by event.nextAttemptAt, event.id
            """)
    List<OutboxEvent> findPendingDue(@Param("now") Instant now, Pageable pageable);
}
