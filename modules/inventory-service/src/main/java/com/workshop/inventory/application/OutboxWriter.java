package com.workshop.inventory.application;

import com.workshop.inventory.domain.OutboxEvent;
import com.workshop.inventory.domain.OutboxEventRepository;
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
    public void recordInventoryCancelled(Long orderId, InventoryCancelledEvent event) {
        try {
            String payload = objectMapper.writeValueAsString(event);
            Instant now = Instant.now();
            outboxEventRepository.save(new OutboxEvent(
                    orderId,
                    "InventoryCancelled",
                    payload,
                    currentTraceparent(),
                    now,
                    now));
        } catch (JacksonException ex) {
            throw new IllegalStateException(
                    "No se pudo serializar InventoryCancelled para el pedido " + orderId, ex);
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
