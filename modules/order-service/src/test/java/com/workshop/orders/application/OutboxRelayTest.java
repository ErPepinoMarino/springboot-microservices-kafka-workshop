package com.workshop.orders.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.workshop.orders.domain.OutboxEvent;
import com.workshop.orders.domain.OutboxEventRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class OutboxRelayTest {

    @Mock
    private OutboxEventRepository outboxEventRepository;

    @Mock
    private KafkaTemplate<Object, Object> kafkaTemplate;

    @Mock
    private ObjectMapper objectMapper;

    @Mock
    private PlatformTransactionManager transactionManager;

    @Mock
    private TransactionStatus transactionStatus;

    private OutboxRelay relay;
    private SimpleMeterRegistry meterRegistry;

    @BeforeEach
    void setUp() {
        when(transactionManager.getTransaction(any(TransactionDefinition.class)))
                .thenReturn(transactionStatus);

        meterRegistry = new SimpleMeterRegistry();
        relay = new OutboxRelay(
                outboxEventRepository,
                kafkaTemplate,
                objectMapper,
                meterRegistry,
                Tracer.NOOP,
                Propagator.NOOP,
                transactionManager,
                50,
                8,
                1000,
                false);
    }

    @Test
    void marksEventProcessedAfterBrokerAck() throws Exception {
        OutboxEvent event = dueEvent(0);
        OrderCreatedEvent payload = new OrderCreatedEvent(42L, Instant.now(), List.of());

        when(outboxEventRepository.findPendingDue(any(Instant.class), any(PageRequest.class)))
                .thenReturn(List.of(event));
        when(objectMapper.readValue(event.getOrderPayload(), OrderCreatedEvent.class))
                .thenReturn(payload);
        when(kafkaTemplate.send(eq("orders.created"), eq("42"), eq(payload)))
                .thenReturn(CompletableFuture.completedFuture(null));

        relay.publishPending();

        assertThat(event.getProcessedAt()).isNotNull();
        assertThat(event.getAttempts()).isZero();
        assertThat(meterRegistry.counter("outbox.published", "event_type", "OrderCreated").count())
                .isEqualTo(1.0);
        verify(outboxEventRepository).save(event);
    }

    @Test
    void schedulesRetryAfterPublishFailure() throws Exception {
        OutboxEvent event = dueEvent(0);
        OrderCreatedEvent payload = new OrderCreatedEvent(42L, Instant.now(), List.of());

        when(outboxEventRepository.findPendingDue(any(Instant.class), any(PageRequest.class)))
                .thenReturn(List.of(event));
        when(objectMapper.readValue(event.getOrderPayload(), OrderCreatedEvent.class))
                .thenReturn(payload);
        when(kafkaTemplate.send(eq("orders.created"), eq("42"), eq(payload)))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker down")));

        Instant before = Instant.now();
        relay.publishPending();

        assertThat(event.getAttempts()).isEqualTo(1);
        assertThat(event.getFailedAt()).isNull();
        assertThat(event.getNextAttemptAt()).isAfterOrEqualTo(before.plusSeconds(10));
        assertThat(event.getLastError()).contains("broker down");
        assertThat(meterRegistry.counter("outbox.publish.failures", "event_type", "OrderCreated").count())
                .isEqualTo(1.0);
        assertThat(meterRegistry.counter("outbox.failed", "event_type", "OrderCreated").count())
                .isZero();
        verify(outboxEventRepository).save(event);
    }

    @Test
    void publishesCancelledEventToCancelledTopic() throws Exception {
        OutboxEvent event = dueEvent(0);
        event.setEventType("OrderCancelled");
        OrderCancelledEvent payload = new OrderCancelledEvent(42L, Instant.now());

        when(outboxEventRepository.findPendingDue(any(Instant.class), any(PageRequest.class)))
                .thenReturn(List.of(event));
        when(objectMapper.readValue(event.getOrderPayload(), OrderCancelledEvent.class))
                .thenReturn(payload);
        when(kafkaTemplate.send(eq("orders.cancelled"), eq("42"), eq(payload)))
                .thenReturn(CompletableFuture.completedFuture(null));

        relay.publishPending();

        assertThat(event.getProcessedAt()).isNotNull();
        verify(outboxEventRepository).save(event);
    }

    @Test
    void marksEventFailedAfterMaxAttempts() throws Exception {
        OutboxEvent event = dueEvent(7);
        OrderCreatedEvent payload = new OrderCreatedEvent(42L, Instant.now(), List.of());

        when(outboxEventRepository.findPendingDue(any(Instant.class), any(PageRequest.class)))
                .thenReturn(List.of(event));
        when(objectMapper.readValue(event.getOrderPayload(), OrderCreatedEvent.class))
                .thenReturn(payload);
        when(kafkaTemplate.send(eq("orders.created"), eq("42"), eq(payload)))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker down")));

        relay.publishPending();

        assertThat(event.getAttempts()).isEqualTo(8);
        assertThat(event.getFailedAt()).isNotNull();
        assertThat(event.getLastError()).contains("broker down");
        assertThat(meterRegistry.counter("outbox.publish.failures", "event_type", "OrderCreated").count())
                .isEqualTo(1.0);
        assertThat(meterRegistry.counter("outbox.failed", "event_type", "OrderCreated").count())
                .isEqualTo(1.0);
        verify(outboxEventRepository).save(event);
    }

    private OutboxEvent dueEvent(int attempts) {
        OutboxEvent event = new OutboxEvent(
                42L,
                "{}",
                Instant.now(),
                Instant.now().minusSeconds(1));
        event.setId(1L);
        event.setAttempts(attempts);
        return event;
    }
}
