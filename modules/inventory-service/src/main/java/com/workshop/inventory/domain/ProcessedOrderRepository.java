package com.workshop.inventory.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProcessedOrderRepository extends JpaRepository<ProcessedOrder, Long> {

    @Modifying
    @Query(value = """
            insert into processed_order (order_id)
            values (:orderId)
            on conflict (order_id) do nothing
            """, nativeQuery = true)
    int insertIfAbsent(@Param("orderId") Long orderId);
}