package com.workshop.orders.application;

import com.workshop.orders.domain.Order;
import com.workshop.orders.domain.OrderItem;
import com.workshop.orders.domain.OrderItemRepository;
import com.workshop.orders.domain.OrderRepository;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.persistence.EntityNotFoundException;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OrderService {

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final OutboxWriter outboxWriter;
    private final MeterRegistry meterRegistry;

    public OrderService(
            OrderRepository orderRepository,
            OrderItemRepository orderItemRepository,
            OutboxWriter outboxWriter,
            MeterRegistry meterRegistry) {
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.outboxWriter = outboxWriter;
        this.meterRegistry = meterRegistry;
    }

    @Transactional
    public Order replaceDraftLines(Long orderId, CreateOrderRequest request) {
        Order order = findOrder(orderId);

        if (!"DRAFT".equals(order.getStatus())) {
            return order;
        }

        Set<String> seen = new LinkedHashSet<>();
        Set<String> duplicates = new LinkedHashSet<>();
        for (CreateOrderItemRequest line : request.getLines()) {
            if (!seen.add(line.getProductId())) {
                duplicates.add(line.getProductId());
            }
        }
        if (!duplicates.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Productos repetidos en el pedido: " + String.join(", ", duplicates));
        }

        orderItemRepository.deleteByIdOrderId(orderId);
        for (CreateOrderItemRequest line : request.getLines()) {
            orderItemRepository.save(new OrderItem(orderId, line.getProductId(), line.getQuantity()));
        }
        return order;
    }

    @Transactional
    public Order submitDraft(Long orderId) {
        Order order = findOrder(orderId);

        if (!"DRAFT".equals(order.getStatus())) {
            return order;
        }

        order.setStatus("PENDING");

        List<OrderCreatedEvent.OrderItemEvent> lines = orderItemRepository.findByIdOrderId(orderId).stream()
                .map(line -> new OrderCreatedEvent.OrderItemEvent(
                        line.getId().getProductId(),
                        line.getQuantity()))
                .toList();

        OrderCreatedEvent event = new OrderCreatedEvent(
                order.getId(),
                order.getCreatedAt(),
                lines);

        outboxWriter.recordOrderCreated(order.getId(), event);
        meterRegistry.counter("orders.submitted").increment();

        return order;
    }

    @Transactional
    public Order cancel(Long orderId) {
        Order order = findOrder(orderId);

        if ("CANCELLING".equals(order.getStatus()) || "CANCELLED".equals(order.getStatus())) {
            return order;
        }
        if (!"PENDING".equals(order.getStatus()) && !"CONFIRMED".equals(order.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "El pedido " + orderId + " no se puede cancelar en estado " + order.getStatus());
        }

        order.setStatus("CANCELLING");
        outboxWriter.recordOrderCancelled(
                order.getId(),
                new OrderCancelledEvent(order.getId(), Instant.now()));
        meterRegistry.counter("orders.cancelled").increment();

        return order;
    }

    private Order findOrder(Long orderId) {
        return orderRepository.findById(orderId)
                .orElseThrow(() -> new EntityNotFoundException("Pedido no encontrado: " + orderId));
    }
}
