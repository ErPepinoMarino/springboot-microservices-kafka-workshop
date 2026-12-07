package com.workshop.inventory.application;

import com.workshop.inventory.domain.OutboxEvent;
import com.workshop.inventory.domain.OutboxEventRepository;
import com.workshop.inventory.domain.ProcessedOrderRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Service
@ConditionalOnProperty(name = "outbox.relay.enabled", havingValue = "true", matchIfMissing = true)
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final Duration[] BACKOFF = {
            Duration.ofSeconds(10),
            Duration.ofSeconds(30),
            Duration.ofMinutes(1),
            Duration.ofMinutes(2),
            Duration.ofMinutes(5),
            Duration.ofMinutes(5),
            Duration.ofMinutes(5),
            Duration.ofMinutes(5)
    };

    private final OutboxEventRepository outboxEventRepository;
    private final ProcessedOrderRepository processedOrderRepository;
    private final KafkaTemplate<Object, Object> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;
    private final Tracer tracer;
    private final Propagator propagator;
    private final TransactionTemplate transactionTemplate;
    private final int batchSize;
    private final int maxAttempts;
    private final long ackTimeoutMs;
    private final boolean schedulingEnabled;
    private volatile boolean running = true;

    public OutboxRelay(
            OutboxEventRepository outboxEventRepository,
            ProcessedOrderRepository processedOrderRepository,
            KafkaTemplate<Object, Object> kafkaTemplate,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry,
            Tracer tracer,
            Propagator propagator,
            PlatformTransactionManager transactionManager,
            @Value("${outbox.relay.batch-size:50}") int batchSize,
            @Value("${outbox.relay.max-attempts:8}") int maxAttempts,
            @Value("${outbox.relay.ack-timeout-ms:10000}") long ackTimeoutMs,
            @Value("${outbox.relay.scheduling-enabled:true}") boolean schedulingEnabled) {
        this.outboxEventRepository = outboxEventRepository;
        this.processedOrderRepository = processedOrderRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;
        this.tracer = tracer;
        this.propagator = propagator;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.batchSize = batchSize;
        this.maxAttempts = maxAttempts;
        this.ackTimeoutMs = ackTimeoutMs;
        this.schedulingEnabled = schedulingEnabled;
    }

    @PreDestroy
    void stop() {
        running = false;
    }

    @Scheduled(
            fixedDelayString = "${outbox.relay.interval-ms:1000}",
            initialDelayString = "${outbox.relay.initial-delay-ms:0}")
    public void scheduledPublish() {
        if (schedulingEnabled) {
            publishPending();
        }
    }

    // shortcut: una sola instancia de relay; usar SELECT ... FOR UPDATE SKIP LOCKED antes de escalar.
    public void publishPending() {
        if (!running) {
            return;
        }

        List<OutboxEvent> events = transactionTemplate.execute(status ->
                outboxEventRepository.findPendingDue(Instant.now(), PageRequest.of(0, batchSize)));

        if (events == null || events.isEmpty()) {
            return;
        }

        for (OutboxEvent event : events) {
            if (!running) {
                return;
            }
            publish(event);
        }
    }

    private void publish(OutboxEvent event) {
        Span span = startPublishSpan(event);
        try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
            try {
                Object payload;
                String topic;
                switch (event.getEventType()) {
                    case "InventoryCancelled" -> {
                        payload = objectMapper.readValue(event.getEventPayload(), InventoryCancelledEvent.class);
                        topic = "inventory.cancelled";
                    }
                    default -> throw new IllegalStateException(
                            "Tipo de evento outbox desconocido: " + event.getEventType());
                }

                kafkaTemplate.send(topic, event.getOrderId().toString(), payload)
                        .get(ackTimeoutMs, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                span.error(ex);
                recordFailure(event, ex);
                return;
            } catch (Exception ex) {
                span.error(ex);
                recordFailure(event, ex);
                return;
            }

            markProcessed(event);
            meterRegistry.counter("outbox.published", "event_type", event.getEventType()).increment();
        } finally {
            span.end();
        }
    }

    private Span startPublishSpan(OutboxEvent event) {
        Map<String, String> carrier = new HashMap<>();
        if (event.getTraceparent() != null) {
            carrier.put("traceparent", event.getTraceparent());
        }
        return propagator.extract(carrier, (map, key) -> map.get(key))
                .name("outbox.publish")
                .tag("messaging.system", "kafka")
                .tag("outbox.event_id", String.valueOf(event.getId()))
                .start();
    }

    private void markProcessed(OutboxEvent event) {
        transactionTemplate.executeWithoutResult(status -> {
            event.setProcessedAt(Instant.now());
            outboxEventRepository.save(event);

            if ("InventoryCancelled".equals(event.getEventType())) {
                processedOrderRepository.findById(event.getOrderId()).ifPresent(state -> {
                    if ("CANCELLED_UNNOTIFIED".equals(state.getState())) {
                        state.setState("CANCELLED");
                        processedOrderRepository.save(state);
                    }
                });
            }
        });
    }

    private void recordFailure(OutboxEvent event, Exception ex) {
        int attempts = event.getAttempts() + 1;
        Instant now = Instant.now();
        event.setAttempts(attempts);
        event.setLastError(errorMessage(ex));

        if (attempts >= maxAttempts) {
            event.setFailedAt(now);
            log.error("Outbox event {} for order {} failed after {} attempts: {}",
                    event.getId(), event.getOrderId(), attempts, event.getLastError());
        } else {
            event.setNextAttemptAt(now.plus(backoffFor(attempts)));
            log.warn("Outbox event {} for order {} failed on attempt {}; next attempt at {}: {}",
                    event.getId(), event.getOrderId(), attempts, event.getNextAttemptAt(),
                    event.getLastError());
        }

        transactionTemplate.executeWithoutResult(status -> outboxEventRepository.save(event));

        meterRegistry.counter("outbox.publish.failures", "event_type", event.getEventType()).increment();
        if (attempts >= maxAttempts) {
            meterRegistry.counter("outbox.failed", "event_type", event.getEventType()).increment();
        }
    }

    private Duration backoffFor(int attempts) {
        return BACKOFF[Math.min(attempts - 1, BACKOFF.length - 1)];
    }

    private String errorMessage(Exception ex) {
        String message = ex.getMessage();
        return ex.getClass().getSimpleName() + (message == null ? "" : ": " + message);
    }
}
