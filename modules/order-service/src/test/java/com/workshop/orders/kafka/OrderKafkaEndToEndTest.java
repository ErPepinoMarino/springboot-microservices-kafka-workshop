package com.workshop.orders.kafka;

import com.workshop.orders.application.CreateDraftRequest;
import com.workshop.orders.application.CreateOrderRequest;
import com.workshop.orders.application.CreateOrderItemRequest;
import com.workshop.orders.application.InventoryCancelledEvent;
import com.workshop.orders.application.InventoryRejectedEvent;
import com.workshop.orders.application.InventoryReservedEvent;
import com.workshop.orders.application.OrderCancelledEvent;
import com.workshop.orders.application.OrderCreatedEvent;
import com.workshop.orders.application.OutboxRelay;
import com.workshop.orders.domain.Order;
import com.workshop.orders.domain.OrderItemRepository;
import com.workshop.orders.domain.OrderRepository;
import com.workshop.orders.domain.OutboxEventRepository;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "outbox.relay.scheduling-enabled=false")
@AutoConfigureTestRestTemplate
@Testcontainers
class OrderKafkaEndToEndTest {

    @Container
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17")
            .withDatabaseName("workshop")
            .withUsername("workshop")
            .withPassword("workshop");

    @Container
    static KafkaContainer kafka = new KafkaContainer("apache/kafka-native:3.8.0");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.kafka.bootstrap-servers", kafka::getBootstrapServers);
    }

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OrderItemRepository orderItemRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private OutboxRelay outboxRelay;

    @Autowired
    private KafkaTemplate<String, InventoryReservedEvent> reservedTemplate;

    @Autowired
    private KafkaTemplate<String, InventoryRejectedEvent> rejectedTemplate;

    @Autowired
    private KafkaTemplate<String, InventoryCancelledEvent> cancelledTemplate;

    @BeforeEach
    void cleanUp() {
        outboxEventRepository.deleteAll();
        orderItemRepository.deleteAll();
        orderRepository.deleteAll();
    }

    @Test
    void shouldSubmitAndConfirmOrder() throws Exception {
        Long orderId = createDraft("cliente@ejemplo.com");
        replaceLines(orderId, List.of(new CreateOrderItemRequest("P1", 2)));

        ResponseEntity<String> submitted = submit(orderId);
        assertThat(submitted.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(submitted.getBody()).contains("PENDING");

        outboxRelay.publishPending();

        ConsumerRecord<String, OrderCreatedEvent> orderCreated =
                consumeNext("orders.created", OrderCreatedEvent.class, orderId, 10);
        assertThat(orderCreated).isNotNull();
        assertThat(orderCreated.key()).isEqualTo(orderId.toString());
        assertThat(orderCreated.value().orderId()).isEqualTo(orderId);

        reservedTemplate.send("inventory.reserved", orderId.toString(),
                new InventoryReservedEvent(orderId, Instant.now())).get();

        awaitStatus(orderId, "CONFIRMED");
        Order order = orderRepository.findById(orderId).orElseThrow();
        assertThat(order.getStatus()).isEqualTo("CONFIRMED");
    }

    @Test
    void shouldSubmitAndRejectOrder() throws Exception {
        Long orderId = createDraft("cliente@ejemplo.com");
        replaceLines(orderId, List.of(new CreateOrderItemRequest("P1", 2)));

        ResponseEntity<String> submitted = submit(orderId);
        assertThat(submitted.getStatusCode()).isEqualTo(HttpStatus.OK);

        outboxRelay.publishPending();

        ConsumerRecord<String, OrderCreatedEvent> orderCreated =
                consumeNext("orders.created", OrderCreatedEvent.class, orderId, 10);
        assertThat(orderCreated).isNotNull();
        assertThat(orderCreated.key()).isEqualTo(orderId.toString());
        assertThat(orderCreated.value().orderId()).isEqualTo(orderId);

        rejectedTemplate.send("inventory.rejected", orderId.toString(),
                new InventoryRejectedEvent(orderId, "INSUFFICIENT_STOCK", Instant.now())).get();

        awaitStatus(orderId, "REJECTED");
        Order order = orderRepository.findById(orderId).orElseThrow();
        assertThat(order.getStatus()).isEqualTo("REJECTED");
    }

    @Test
    void shouldIgnoreRedeliveryOfResult() throws Exception {
        Long orderId = createDraft("cliente@ejemplo.com");
        replaceLines(orderId, List.of(new CreateOrderItemRequest("P1", 2)));
        submit(orderId);
        outboxRelay.publishPending();
        ConsumerRecord<String, OrderCreatedEvent> orderCreated =
                consumeNext("orders.created", OrderCreatedEvent.class, orderId, 10);
        assertThat(orderCreated).isNotNull();
        assertThat(orderCreated.value().orderId()).isEqualTo(orderId);

        reservedTemplate.send("inventory.reserved", orderId.toString(),
                new InventoryReservedEvent(orderId, Instant.now())).get();
        RecordMetadata redelivery = reservedTemplate.send("inventory.reserved", orderId.toString(),
                new InventoryReservedEvent(orderId, Instant.now())).get().getRecordMetadata();

        awaitConsumed(redelivery, "order-service");
        awaitStatus(orderId, "CONFIRMED");
        Order order = orderRepository.findById(orderId).orElseThrow();
        assertThat(order.getStatus()).isEqualTo("CONFIRMED");
    }

    @Test
    void shouldSendMalformedInventoryEventToDlt() throws Exception {
        Long orderId = 999_999L;

        cancelledTemplate.send(
                "inventory.cancelled",
                orderId.toString(),
                new InventoryCancelledEvent(null, Instant.now())).get();

        ConsumerRecord<String, InventoryCancelledEvent> dlt = consumeNext(
                "inventory.cancelled.DLT", InventoryCancelledEvent.class, orderId, 15);

        assertThat(dlt).isNotNull();
        assertThat(dlt.key()).isEqualTo(orderId.toString());
        assertThat(dlt.value().orderId()).isNull();
    }

    @Test
    void shouldCancelConfirmedOrderAndPublishCancelledEvent() throws Exception {
        Long orderId = createDraft("cancelacion@ejemplo.com");
        replaceLines(orderId, List.of(new CreateOrderItemRequest("P1", 2)));

        submit(orderId);
        outboxRelay.publishPending();
        ConsumerRecord<String, OrderCreatedEvent> orderCreated =
                consumeNext("orders.created", OrderCreatedEvent.class, orderId, 10);
        assertThat(orderCreated).isNotNull();

        reservedTemplate.send("inventory.reserved", orderId.toString(),
                new InventoryReservedEvent(orderId, Instant.now())).get();
        awaitStatus(orderId, "CONFIRMED");

        ResponseEntity<String> cancelled = cancel(orderId);
        assertThat(cancelled.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(cancelled.getBody()).contains("CANCELLING");

        outboxRelay.publishPending();
        ConsumerRecord<String, OrderCancelledEvent> orderCancelled =
                consumeNext("orders.cancelled", OrderCancelledEvent.class, orderId, 10);
        assertThat(orderCancelled).isNotNull();
        assertThat(orderCancelled.value().orderId()).isEqualTo(orderId);

        cancelledTemplate.send("inventory.cancelled", orderId.toString(),
                new InventoryCancelledEvent(orderId, Instant.now())).get();

        awaitStatus(orderId, "CANCELLED");
    }

    private void awaitStatus(Long orderId, String expectedStatus) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < deadline) {
            String actualStatus = orderRepository.findById(orderId).orElseThrow().getStatus();
            if (expectedStatus.equals(actualStatus)) {
                return;
            }
            Thread.sleep(100);
        }

        assertThat(orderRepository.findById(orderId).orElseThrow().getStatus()).isEqualTo(expectedStatus);
    }

    private void awaitConsumed(RecordMetadata metadata, String groupId) throws Exception {
        TopicPartition partition = new TopicPartition(metadata.topic(), metadata.partition());
        long expectedOffset = metadata.offset() + 1;
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        Properties props = new Properties();
        props.put(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());

        try (AdminClient admin = AdminClient.create(props)) {
            while (System.nanoTime() < deadline) {
                Map<TopicPartition, OffsetAndMetadata> offsets =
                        admin.listConsumerGroupOffsets(groupId)
                                .partitionsToOffsetAndMetadata()
                                .get(1, TimeUnit.SECONDS);
                OffsetAndMetadata committed = offsets.get(partition);
                if (committed != null && committed.offset() >= expectedOffset) {
                    return;
                }
                Thread.sleep(100);
            }
        }

        throw new AssertionError("El grupo " + groupId + " no consumió el offset "
                + expectedOffset + " de " + partition);
    }

    private Long createDraft(String email) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<CreateDraftRequest> entity = new HttpEntity<>(new CreateDraftRequest(email), headers);
        ResponseEntity<Order> response = restTemplate.withBasicAuth("user", "password").exchange(
                "/orders/drafts", HttpMethod.POST, entity, Order.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getStatus()).isEqualTo("DRAFT");
        return response.getBody().getId();
    }

    private ResponseEntity<String> replaceLines(Long orderId, List<CreateOrderItemRequest> lines) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<CreateOrderRequest> entity = new HttpEntity<>(new CreateOrderRequest(lines), headers);
        return restTemplate.withBasicAuth("user", "password").exchange(
                "/orders/" + orderId, HttpMethod.PUT, entity, String.class);
    }

    private ResponseEntity<String> submit(Long orderId) {
        return restTemplate.withBasicAuth("user", "password").exchange(
                "/orders/" + orderId + "/submit", HttpMethod.POST, null, String.class);
    }

    private ResponseEntity<String> cancel(Long orderId) {
        return restTemplate.withBasicAuth("user", "password").exchange(
                "/orders/" + orderId + "/cancel", HttpMethod.POST, null, String.class);
    }
    
    private <T> ConsumerRecord<String, T> consumeNext(
            String topic, Class<T> type, Long orderId, int seconds) throws Exception {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-consumer-" + topic + "-" + System.currentTimeMillis());
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, org.springframework.kafka.support.serializer.JacksonJsonDeserializer.class.getName());
        props.put("spring.json.trusted.packages", "com.workshop.orders");
        props.put("spring.json.type.mapping",
                "OrderCreated:com.workshop.orders.application.OrderCreatedEvent,"
                        + "OrderCancelled:com.workshop.orders.application.OrderCancelledEvent,"
                        + "InventoryCancelled:com.workshop.orders.application.InventoryCancelledEvent");
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");

        try (KafkaConsumer<String, T> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(topic));
            long start = System.currentTimeMillis();
            while (System.currentTimeMillis() - start < seconds * 1000L) {
                var records = consumer.poll(Duration.ofMillis(500));
                for (var record : records) {
                    if (orderId.toString().equals(record.key())) {
                        return record;
                    }
                }
            }
            return null;
        }
    }
}