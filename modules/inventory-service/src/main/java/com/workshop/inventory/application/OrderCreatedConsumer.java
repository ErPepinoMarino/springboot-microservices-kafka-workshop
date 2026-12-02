package com.workshop.inventory.application;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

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

            if (inventoryService.reserveOrder(request)) {
                eventProducer.sendReserved(event.orderId());
            }
        } catch (ResponseStatusException ex) {
            if (!ex.getStatusCode().is4xxClientError()) {
                throw ex;
            }
            String reason = ex.getReason() != null ? ex.getReason() : ex.getMessage();
            eventProducer.sendRejected(event.orderId(), reason);
        }
    }
}