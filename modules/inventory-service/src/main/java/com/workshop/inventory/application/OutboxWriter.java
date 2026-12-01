package com.workshop.inventory.application;

import com.workshop.inventory.domain.OutboxEvent;
import com.workshop.inventory.domain.OutboxEventRepository;
import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Service
public class OutboxWriter {

    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;

    public OutboxWriter(OutboxEventRepository outboxEventRepository, ObjectMapper objectMapper) {
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordInventoryCancelled(Long orderId, InventoryCancelledEvent event) {
        try {
            String payload = objectMapper.writeValueAsString(event);
            Instant now = Instant.now();
            outboxEventRepository.save(
                    new OutboxEvent(orderId, "InventoryCancelled", payload, now, now));
        } catch (JacksonException ex) {
            throw new IllegalStateException(
                    "No se pudo serializar InventoryCancelled para el pedido " + orderId, ex);
        }
    }
}
