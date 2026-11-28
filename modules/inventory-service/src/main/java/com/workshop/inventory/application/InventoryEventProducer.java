package com.workshop.inventory.application;

import java.time.Instant;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

@Service
public class InventoryEventProducer {

    private static final String INVENTORY_RESERVED_TOPIC = "inventory.reserved";
    private static final String INVENTORY_REJECTED_TOPIC = "inventory.rejected";

    private final KafkaTemplate<String, InventoryReservedEvent> reservedTemplate;
    private final KafkaTemplate<String, InventoryRejectedEvent> rejectedTemplate;

    public InventoryEventProducer(
            KafkaTemplate<String, InventoryReservedEvent> reservedTemplate,
            KafkaTemplate<String, InventoryRejectedEvent> rejectedTemplate) {
        this.reservedTemplate = reservedTemplate;
        this.rejectedTemplate = rejectedTemplate;
    }

    public void sendReserved(Long orderId) {
        reservedTemplate.send(INVENTORY_RESERVED_TOPIC, orderId.toString(),
                new InventoryReservedEvent(orderId, Instant.now()));
    }

    public void sendRejected(Long orderId, String reason) {
        rejectedTemplate.send(INVENTORY_REJECTED_TOPIC, orderId.toString(),
                new InventoryRejectedEvent(orderId, reason, Instant.now()));
    }
}