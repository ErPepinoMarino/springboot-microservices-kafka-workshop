package com.workshop.orders.application;

import java.time.Instant;

public record InventoryCancelledEvent(Long orderId, Instant cancelledAt) {
}
