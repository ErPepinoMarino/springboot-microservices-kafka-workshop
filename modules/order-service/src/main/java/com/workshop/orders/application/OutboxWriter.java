package com.workshop.orders.application;

import com.workshop.orders.domain.OutboxEvent;
import com.workshop.orders.domain.OutboxEventRepository;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Service
public class OutboxWriter {

    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;
    private final Tracer tracer;
    private final Propagator propagator;

    public OutboxWriter(
            OutboxEventRepository outboxEventRepository,
            ObjectMapper objectMapper,
            Tracer tracer,
            Propagator propagator) {
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
        this.tracer = tracer;
        this.propagator = propagator;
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
            outboxEventRepository.save(new OutboxEvent(
                    orderId, eventType, payload, currentTraceparent(), now, now));
        } catch (JacksonException ex) {
            throw new IllegalStateException(
                    "No se pudo serializar " + eventType + " para el pedido " + orderId, ex);
        }
    }

    private String currentTraceparent() {
        Span span = tracer.currentSpan();
        if (span == null || span.isNoop()) {
            return null;
        }
        Map<String, String> carrier = new HashMap<>();
        propagator.inject(span.context(), carrier, (map, key, value) -> map.put(key, value));
        return carrier.get("traceparent");
    }
}
