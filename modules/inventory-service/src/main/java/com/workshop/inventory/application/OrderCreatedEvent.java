package com.workshop.inventory.application;

import java.time.Instant;
import java.util.List;

public record OrderCreatedEvent(
        Long orderId,
        Instant createdAt,
        List<OrderItemEvent> lines
) {

    public record OrderItemEvent(String productId, int quantity) {
    }
}