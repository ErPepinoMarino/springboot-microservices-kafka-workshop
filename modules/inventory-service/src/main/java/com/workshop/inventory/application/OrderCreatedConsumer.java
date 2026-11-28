package com.workshop.inventory.application;

import com.workshop.inventory.application.InventoryService;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;

@Service
public class OrderCreatedConsumer {

    private final InventoryService inventoryService;
    private final InventoryEventProducer eventProducer;

    public OrderCreatedConsumer(InventoryService inventoryService,
                                InventoryEventProducer eventProducer) {
        this.inventoryService = inventoryService;
        this.eventProducer = eventProducer;
    }

    @KafkaListener(topics = "orders.created", groupId = "inventory-service")
    public void consume(OrderCreatedEvent event) {
        try {
            var request = new ReserveOrderRequest(
                    event.orderId(),
                    event.lines().stream()
                            .map(line -> new ReserveOrderRequest.ReserveOrderItemRequest(line.productId(), line.quantity()))
                            .toList()
            );

            inventoryService.reserveOrder(request);

            eventProducer.sendReserved(event.orderId());
        } catch (Exception ex) {
            eventProducer.sendRejected(event.orderId(), ex.getMessage());
        }
    }
}