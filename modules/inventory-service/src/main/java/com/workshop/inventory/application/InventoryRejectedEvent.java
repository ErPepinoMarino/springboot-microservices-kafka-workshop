package com.workshop.inventory.application;

import java.time.Instant;

public record InventoryRejectedEvent(
        Long orderId,
        String reason,
        Instant rejectedAt
) {
}