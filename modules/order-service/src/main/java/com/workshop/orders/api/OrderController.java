package com.workshop.orders.api;

import com.workshop.orders.application.CreateDraftRequest;
import com.workshop.orders.application.CreateOrderRequest;
import com.workshop.orders.application.OrderCreatedEvent;
import com.workshop.orders.application.OrderEventProducer;
import com.workshop.orders.application.OrderService;
import com.workshop.orders.domain.Order;
import com.workshop.orders.domain.OrderItem;
import com.workshop.orders.domain.OrderItemRepository;
import com.workshop.orders.domain.OrderRepository;
import jakarta.persistence.EntityNotFoundException;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/orders")
public class OrderController {

    private final OrderRepository orderRepository;
    private final OrderService orderService;
    private final OrderItemRepository orderItemRepository;
    private final OrderEventProducer orderEventProducer;

    public OrderController(OrderRepository orderRepository,
                           OrderService orderService,
                           OrderItemRepository orderItemRepository,
                           OrderEventProducer orderEventProducer) {
        this.orderRepository = orderRepository;
        this.orderService = orderService;
        this.orderItemRepository = orderItemRepository;
        this.orderEventProducer = orderEventProducer;
    }

    @PostMapping("/drafts")
    public ResponseEntity<Order> createDraft(@Valid @RequestBody CreateDraftRequest request) {
        Order order = new Order(
                request.getCustomerEmail(),
                "DRAFT",
                Instant.now()
        );

        Order saved = orderRepository.save(order);

        return ResponseEntity.status(HttpStatus.CREATED).body(saved);
    }

    @GetMapping("/{orderId}")
    public ResponseEntity<Order> getOrder(@PathVariable Long orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new EntityNotFoundException("Pedido no encontrado: " + orderId));
        return ResponseEntity.ok(order);
    }

    @PutMapping("/{orderId}")
    public ResponseEntity<Order> replaceDraftLines(
            @PathVariable Long orderId,
            @Valid @RequestBody CreateOrderRequest request
    ) {
        return ResponseEntity.ok(orderService.replaceDraftLines(orderId, request));
    }

    @PostMapping("/{orderId}/submit")
    public ResponseEntity<Order> submitDraft(@PathVariable Long orderId) {
        Order order = orderService.submitDraft(orderId);

        if ("PENDING".equals(order.getStatus())) {
            try {
                List<OrderItem> lines = orderItemRepository.findByIdOrderId(orderId);

                List<OrderCreatedEvent.OrderItemEvent> lineEvents = lines.stream()
                        .map(line -> new OrderCreatedEvent.OrderItemEvent(
                                line.getId().getProductId(),
                                line.getQuantity()))
                        .toList();

                OrderCreatedEvent event = new OrderCreatedEvent(
                        order.getId(),
                        order.getCreatedAt(),
                        lineEvents
                );

                orderEventProducer.sendOrderCreated(event);
            } catch (Exception ex) {
                // Deuda técnica: pedido en PENDING pero evento no publicado a Kafka.
                // Se resolverá con Transactional Outbox en Fase 5.
                throw new ResponseStatusException(
                        HttpStatus.INTERNAL_SERVER_ERROR,
                        "Pedido creado pero no se pudo publicar el evento de creación: " + ex.getMessage()
                );
            }
        }

        return ResponseEntity.ok(order);
    }
}
