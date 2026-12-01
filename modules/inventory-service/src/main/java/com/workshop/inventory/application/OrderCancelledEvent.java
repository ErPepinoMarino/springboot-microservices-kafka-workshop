package com.workshop.inventory.application;

import java.time.Instant;

public record OrderCancelledEvent(Long orderId, Instant cancelledAt) {
}
