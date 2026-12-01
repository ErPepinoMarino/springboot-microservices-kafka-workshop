package com.workshop.inventory.application;

import java.time.Instant;

public record InventoryCancelledEvent(Long orderId, Instant cancelledAt) {
}
