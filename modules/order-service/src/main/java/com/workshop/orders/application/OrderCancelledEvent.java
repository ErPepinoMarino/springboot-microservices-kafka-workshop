package com.workshop.orders.application;

import java.time.Instant;

public record OrderCancelledEvent(Long orderId, Instant cancelledAt) {
}
