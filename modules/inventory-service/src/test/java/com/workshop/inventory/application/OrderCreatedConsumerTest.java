package com.workshop.inventory.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class OrderCreatedConsumerTest {

    @Mock
    private InventoryService inventoryService;

    @Mock
    private InventoryEventProducer eventProducer;

    private OrderCreatedConsumer consumer;
    private SimpleMeterRegistry meterRegistry;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        consumer = new OrderCreatedConsumer(inventoryService, eventProducer, meterRegistry);
    }

    @Test
    void sendsRejectedForBusinessFailure() {
        OrderCreatedEvent event = event();

        when(inventoryService.reserveOrder(any()))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Stock insuficiente"));

        consumer.consume(event);

        verify(eventProducer).sendRejected(event.orderId(), "Stock insuficiente");
        assertThat(meterRegistry.counter("inventory.rejected").count()).isEqualTo(1.0);
    }

    @Test
    void propagatesTechnicalFailureWithoutRejecting() {
        OrderCreatedEvent event = event();

        when(inventoryService.reserveOrder(any()))
                .thenThrow(new DataAccessResourceFailureException("db down"));

        assertThatThrownBy(() -> consumer.consume(event))
                .isInstanceOf(DataAccessResourceFailureException.class);
        verifyNoInteractions(eventProducer);
    }

    private OrderCreatedEvent event() {
        return new OrderCreatedEvent(
                42L,
                Instant.now(),
                List.of(new OrderCreatedEvent.OrderItemEvent("P1", 1)));
    }
}
