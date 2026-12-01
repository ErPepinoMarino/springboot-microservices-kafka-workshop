package com.workshop.orders.application;

import com.workshop.orders.domain.OutboxEvent;
import com.workshop.orders.domain.OutboxEventRepository;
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
    public void recordOrderCreated(Long orderId, OrderCreatedEvent event) {
        record(orderId, "OrderCreated", event);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordOrderCancelled(Long orderId, OrderCancelledEvent event) {
        record(orderId, "OrderCancelled", event);
    }

    private void record(Long orderId, String eventType, Object event) {
        try {
            String payload = objectMapper.writeValueAsString(event);
            Instant now = Instant.now();
            outboxEventRepository.save(new OutboxEvent(orderId, eventType, payload, now, now));
        } catch (JacksonException ex) {
            throw new IllegalStateException(
                    "No se pudo serializar " + eventType + " para el pedido " + orderId, ex);
        }
    }
}
