package com.workshop.orders.application;

import java.time.Instant;

public record InventoryReservedEvent(
        Long orderId,
        Instant reservedAt
) {
}