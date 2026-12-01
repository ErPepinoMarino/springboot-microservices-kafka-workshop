package com.workshop.orders.application;

import com.workshop.orders.domain.Order;
import com.workshop.orders.domain.OrderRepository;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderEventConsumer {

    private final OrderRepository orderRepository;

    public OrderEventConsumer(OrderRepository orderRepository) {
        this.orderRepository = orderRepository;
    }

    @KafkaListener(topics = "inventory.reserved", groupId = "order-service")
    @Transactional
    public void onReserved(InventoryReservedEvent event) {
        Order order = findOrder(event.orderId());
        if ("PENDING".equals(order.getStatus())) {
            order.setStatus("CONFIRMED");
            orderRepository.save(order);
        }
    }

    @KafkaListener(topics = "inventory.rejected", groupId = "order-service")
    @Transactional
    public void onRejected(InventoryRejectedEvent event) {
        Order order = findOrder(event.orderId());
        if ("PENDING".equals(order.getStatus())) {
            order.setStatus("REJECTED");
            orderRepository.save(order);
        }
    }

    @KafkaListener(topics = "inventory.cancelled", groupId = "order-service")
    @Transactional
    public void onInventoryCancelled(InventoryCancelledEvent event) {
        Order order = findOrder(event.orderId());
        if ("CANCELLING".equals(order.getStatus())) {
            order.setStatus("CANCELLED");
            orderRepository.save(order);
        }
    }

    private Order findOrder(Long orderId) {
        return orderRepository.findById(orderId)
                .orElseThrow(() -> new EntityNotFoundException("Pedido no encontrado: " + orderId));
    }
}