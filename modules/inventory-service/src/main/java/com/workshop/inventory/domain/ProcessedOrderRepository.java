package com.workshop.inventory.domain;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProcessedOrderRepository extends JpaRepository<ProcessedOrder, Long> {

    @Modifying
    @Query(value = """
            insert into processed_order (order_id, state)
            values (:orderId, :state)
            on conflict (order_id) do nothing
            """, nativeQuery = true)
    int insertIfAbsent(@Param("orderId") Long orderId, @Param("state") String state);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from ProcessedOrder p where p.orderId = :orderId")
    Optional<ProcessedOrder> findByIdForUpdate(@Param("orderId") Long orderId);
}
