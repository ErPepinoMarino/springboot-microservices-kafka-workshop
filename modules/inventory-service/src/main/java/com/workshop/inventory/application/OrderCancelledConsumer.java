package com.workshop.inventory.application;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;

@Service
public class OrderCancelledConsumer {

    private final InventoryService inventoryService;

    public OrderCancelledConsumer(InventoryService inventoryService) {
        this.inventoryService = inventoryService;
    }

    @KafkaListener(topics = "orders.cancelled", groupId = "inventory-service")
    public void consume(OrderCancelledEvent event) {
        inventoryService.cancelOrder(event.orderId());
    }
}
