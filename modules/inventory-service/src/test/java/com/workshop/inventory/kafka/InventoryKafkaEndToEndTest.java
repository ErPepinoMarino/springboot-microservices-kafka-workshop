package com.workshop.inventory.kafka;

import com.workshop.inventory.application.InventoryRejectedEvent;
import com.workshop.inventory.application.InventoryReservedEvent;
import com.workshop.inventory.application.OrderCreatedEvent;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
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
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Testcontainers
class InventoryKafkaEndToEndTest {

    private static final AtomicLong ORDER_IDS = new AtomicLong(System.currentTimeMillis());

    @Container
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17")
            .withDatabaseName("workshop_inventory")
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
        registry.add("spring.kafka.producer.properties.spring.json.type.mapping", () ->
                "OrderCreated:com.workshop.inventory.application.OrderCreatedEvent,"
                        + "InventoryReserved:com.workshop.inventory.application.InventoryReservedEvent,"
                        + "InventoryRejected:com.workshop.inventory.application.InventoryRejectedEvent");
    }

    @Autowired
    private KafkaTemplate<String, OrderCreatedEvent> orderCreatedTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void seedStock() {
        jdbcTemplate.update("DELETE FROM registro_ordenes");
        jdbcTemplate.update("DELETE FROM processed_order");
        jdbcTemplate.update("DELETE FROM stock_disponible");
        jdbcTemplate.update(
                "INSERT INTO stock_disponible (product_id, available_quantity) VALUES (?, ?)", "P1", 10);
        jdbcTemplate.update(
                "INSERT INTO stock_disponible (product_id, available_quantity) VALUES (?, ?)", "P2", 5);
    }

    @Test
    void shouldReserveStockAndPublishReservedEvent() throws Exception {
        OrderCreatedEvent event = new OrderCreatedEvent(
                ORDER_IDS.incrementAndGet(),
                Instant.now(),
                List.of(new OrderCreatedEvent.OrderItemEvent("P1", 2))
        );

        orderCreatedTemplate.send("orders.created", event.orderId().toString(), event).get();

        ConsumerRecord<String, InventoryReservedEvent> received = consumeNext(
                "inventory.reserved", InventoryReservedEvent.class, event.orderId(), 10);
        assertThat(received).isNotNull();
        assertThat(received.key()).isEqualTo(event.orderId().toString());
        assertThat(received.value().orderId()).isEqualTo(event.orderId());
    }

    @Test
    void shouldPublishRejectedWhenStockInsufficient() throws Exception {
        OrderCreatedEvent event = new OrderCreatedEvent(
                ORDER_IDS.incrementAndGet(),
                Instant.now(),
                List.of(new OrderCreatedEvent.OrderItemEvent("P1", 999))
        );

        orderCreatedTemplate.send("orders.created", event.orderId().toString(), event).get();

        ConsumerRecord<String, InventoryRejectedEvent> received = consumeNext(
                "inventory.rejected", InventoryRejectedEvent.class, event.orderId(), 10);
        assertThat(received).isNotNull();
        assertThat(received.key()).isEqualTo(event.orderId().toString());
        assertThat(received.value().orderId()).isEqualTo(event.orderId());
    }

    @Test
    void shouldPublishRejectedWhenUnknownSku() throws Exception {
        OrderCreatedEvent event = new OrderCreatedEvent(
                ORDER_IDS.incrementAndGet(),
                Instant.now(),
                List.of(new OrderCreatedEvent.OrderItemEvent("PX", 1))
        );

        orderCreatedTemplate.send("orders.created", event.orderId().toString(), event).get();

        ConsumerRecord<String, InventoryRejectedEvent> received = consumeNext(
                "inventory.rejected", InventoryRejectedEvent.class, event.orderId(), 10);
        assertThat(received).isNotNull();
        assertThat(received.key()).isEqualTo(event.orderId().toString());
        assertThat(received.value().orderId()).isEqualTo(event.orderId());
    }

    @Test
    void shouldApplyRedeliveryOnlyOnce() throws Exception {
        OrderCreatedEvent event = new OrderCreatedEvent(
                ORDER_IDS.incrementAndGet(),
                Instant.now(),
                List.of(new OrderCreatedEvent.OrderItemEvent("P1", 2))
        );

        orderCreatedTemplate.send("orders.created", event.orderId().toString(), event).get();
        RecordMetadata redelivery = orderCreatedTemplate
                .send("orders.created", event.orderId().toString(), event)
                .get()
                .getRecordMetadata();

        ConsumerRecord<String, InventoryReservedEvent> result = consumeNext(
                "inventory.reserved", InventoryReservedEvent.class, event.orderId(), 10);
        assertThat(result).isNotNull();
        assertThat(result.value().orderId()).isEqualTo(event.orderId());

        awaitConsumed(redelivery);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT available_quantity FROM stock_disponible WHERE product_id = ?", Integer.class, "P1"))
                .isEqualTo(8);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM registro_ordenes WHERE order_id = ?", Integer.class, event.orderId()))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM processed_order WHERE order_id = ?", Integer.class, event.orderId()))
                .isEqualTo(1);
    }

    private void awaitConsumed(RecordMetadata metadata) throws Exception {
        TopicPartition partition = new TopicPartition(metadata.topic(), metadata.partition());
        long expectedOffset = metadata.offset() + 1;
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        Properties props = new Properties();
        props.put(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());

        try (AdminClient admin = AdminClient.create(props)) {
            while (System.nanoTime() < deadline) {
                Map<TopicPartition, org.apache.kafka.clients.consumer.OffsetAndMetadata> offsets =
                        admin.listConsumerGroupOffsets("inventory-service")
                                .partitionsToOffsetAndMetadata()
                                .get(1, TimeUnit.SECONDS);
                var committed = offsets.get(partition);
                if (committed != null && committed.offset() >= expectedOffset) {
                    return;
                }
                Thread.sleep(100);
            }
        }

        throw new AssertionError("Inventory no consumió el offset " + expectedOffset + " de " + partition);
    }

    private <T> ConsumerRecord<String, T> consumeNext(
            String topic, Class<T> type, Long orderId, int seconds) throws Exception {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-consumer-" + topic + "-" + System.currentTimeMillis());
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, org.springframework.kafka.support.serializer.JacksonJsonDeserializer.class.getName());
        props.put("spring.json.trusted.packages", "com.workshop.inventory.application");
        props.put("spring.json.type.mapping",
                "InventoryReserved:com.workshop.inventory.application.InventoryReservedEvent,"
                        + "InventoryRejected:com.workshop.inventory.application.InventoryRejectedEvent");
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