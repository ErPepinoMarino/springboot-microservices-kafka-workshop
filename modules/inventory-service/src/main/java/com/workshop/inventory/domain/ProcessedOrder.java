package com.workshop.inventory.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "processed_order")
public class ProcessedOrder {

    @Id
    @Column(name = "order_id", nullable = false)
    private Long orderId;

    @Column(name = "processed_at", nullable = false)
    private Instant processedAt;

    @Column(name = "state", nullable = false)
    private String state;

    public ProcessedOrder() {
    }

    public ProcessedOrder(Long orderId, Instant processedAt) {
        this(orderId, "RESERVED", processedAt);
    }

    public ProcessedOrder(Long orderId, String state, Instant processedAt) {
        this.orderId = orderId;
        this.state = state;
        this.processedAt = processedAt;
    }

    public Long getOrderId() {
        return orderId;
    }

    public Instant getProcessedAt() {
        return processedAt;
    }

    public String getState() {
        return state;
    }

    public void setState(String state) {
        this.state = state;
    }
}