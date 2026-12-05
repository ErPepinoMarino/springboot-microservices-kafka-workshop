package com.workshop.inventory.application;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OrderCreatedConsumer {

    private final InventoryService inventoryService;
    private final InventoryEventProducer eventProducer;
    private final MeterRegistry meterRegistry;

    public OrderCreatedConsumer(InventoryService inventoryService,
                                InventoryEventProducer eventProducer,
                                MeterRegistry meterRegistry) {
        this.inventoryService = inventoryService;
        this.eventProducer = eventProducer;
        this.meterRegistry = meterRegistry;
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
            meterRegistry.counter("inventory.rejected").increment();
        }
    }
}