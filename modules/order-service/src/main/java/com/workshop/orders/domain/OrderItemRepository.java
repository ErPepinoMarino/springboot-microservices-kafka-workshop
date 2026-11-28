package com.workshop.orders.domain;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderItemRepository extends JpaRepository<OrderItem, OrderItemId> {

    void deleteByIdOrderId(Long orderId);

    List<OrderItem> findByIdOrderId(Long orderId);
}
