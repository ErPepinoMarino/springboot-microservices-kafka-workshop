package com.workshop.inventory.application;

import java.time.Instant;

public record InventoryReservedEvent(
        Long orderId,
        Instant reservedAt
) {
}