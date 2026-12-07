package com.workshop.orders.api;

import com.workshop.orders.application.CreateDraftRequest;
import com.workshop.orders.application.CreateOrderItemRequest;
import com.workshop.orders.application.CreateOrderRequest;
import com.workshop.orders.domain.Order;
import com.workshop.orders.domain.OrderItem;
import com.workshop.orders.domain.OrderItemRepository;
import com.workshop.orders.domain.OrderRepository;
import com.workshop.orders.domain.OutboxEvent;
import com.workshop.orders.domain.OutboxEventRepository;
import java.util.List;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "outbox.relay.enabled=false")
@Testcontainers
@AutoConfigureTestRestTemplate
class OrderControllerIntegrationTest {

        @Container
        static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17")
                .withDatabaseName("workshop")
                .withUsername("workshop")
                .withPassword("workshop");

        @DynamicPropertySource
        static void configureProperties(DynamicPropertyRegistry registry) {
                registry.add("spring.datasource.url", postgres::getJdbcUrl);
                registry.add("spring.datasource.username", postgres::getUsername);
                registry.add("spring.datasource.password", postgres::getPassword);
        }

        @Autowired
        private TestRestTemplate restTemplate;

        @Autowired
        private OrderItemRepository orderItemRepository;

        @Autowired
        private OrderRepository orderRepository;

        @Autowired
        private OutboxEventRepository outboxEventRepository;

        @Test
        void shouldCancelPendingOrderAndWriteOutboxOnce() {
                Long orderId = createDraft("cancela@ejemplo.com");
                replaceLines(orderId, new CreateOrderRequest(List.of(
                        new CreateOrderItemRequest("patatas", 1)
                )));
                submit(orderId);

                ResponseEntity<String> first = cancel(orderId);
                ResponseEntity<String> second = cancel(orderId);

                assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
                assertThat(first.getBody()).contains("CANCELLING");
                assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
                assertThat(second.getBody()).contains("CANCELLING");
                assertThat(cancelledOutboxOf(orderId))
                        .hasSize(1)
                        .allMatch(event -> event.getTraceparent() != null
                                && event.getTraceparent().startsWith("00-"));
        }

        @Test
        void shouldCancelConfirmedOrder() {
                Long orderId = createDraft("confirmado@ejemplo.com");
                replaceLines(orderId, new CreateOrderRequest(List.of(
                        new CreateOrderItemRequest("patatas", 1)
                )));
                submit(orderId);

                Order order = orderRepository.findById(orderId).orElseThrow();
                order.setStatus("CONFIRMED");
                orderRepository.save(order);

                ResponseEntity<String> response = cancel(orderId);

                assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
                assertThat(response.getBody()).contains("CANCELLING");
                assertThat(cancelledOutboxOf(orderId)).hasSize(1);
        }

        @Test
        void shouldRejectCancelOfDraft() {
                Long orderId = createDraft("borrador@ejemplo.com");

                assertThat(cancel(orderId).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                assertThat(cancelledOutboxOf(orderId)).isEmpty();
        }

        @Test
        void shouldAddModifyAndDeleteLinesWithPut() {
        Long orderId = createDraft("cliente@ejemplo.com");

        ResponseEntity<String> first = replaceLines(orderId, new CreateOrderRequest(List.of(
                new CreateOrderItemRequest("patatas", 1),
                new CreateOrderItemRequest("queso", 2)
        )));

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(first.getBody()).contains("DRAFT");
        assertThat(itemsOf(orderId)).extracting(item -> item.getId().getProductId())
                .containsExactlyInAnyOrder("patatas", "queso");

        ResponseEntity<String> second = replaceLines(orderId, new CreateOrderRequest(List.of(
                new CreateOrderItemRequest("patatas", 3),
                new CreateOrderItemRequest("pan", 1)
        )));

        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getBody()).contains("DRAFT");

        List<OrderItem> items = itemsOf(orderId);
        assertThat(items).extracting(item -> item.getId().getProductId())
                .containsExactlyInAnyOrder("patatas", "pan");
        assertThat(items).extracting(item -> item.getQuantity())
                .containsExactlyInAnyOrder(3, 1);
        }

        @Test
        void shouldRejectRepeatedProducts() {
        Long orderId = createDraft("cliente@ejemplo.com");

        CreateOrderRequest request = new CreateOrderRequest(List.of(
                new CreateOrderItemRequest("patatas", 1),
                new CreateOrderItemRequest("queso", 2),
                new CreateOrderItemRequest("patatas", 2)
        ));

        ResponseEntity<String> response = replaceLines(orderId, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).contains("Productos repetidos en el pedido: patatas");
        assertThat(itemsOf(orderId)).isEmpty();
        }

        @Test
        void shouldSubmitDraftAndIgnoreResubmission() {
                Long orderId = createDraft("cliente@ejemplo.com");
                replaceLines(orderId, new CreateOrderRequest(List.of(
                        new CreateOrderItemRequest("patatas", 1)
                )));

                ResponseEntity<String> submitted = submit(orderId);
                ResponseEntity<String> retried = submit(orderId);

                assertThat(submitted.getStatusCode()).isEqualTo(HttpStatus.OK);
                assertThat(submitted.getBody()).contains("PENDING");
                assertThat(retried.getStatusCode()).isEqualTo(HttpStatus.OK);
                assertThat(retried.getBody()).contains("PENDING");
        }

        @Test
        void shouldGetOrderByIdAndReturnNotFoundForUnknownOrder() {
                Long orderId = createDraft("consulta@ejemplo.com");

                ResponseEntity<Order> found = restTemplate
                        .withBasicAuth("user", "password")
                        .getForEntity("/orders/" + orderId, Order.class);

                assertThat(found.getStatusCode()).isEqualTo(HttpStatus.OK);
                assertThat(found.getBody()).isNotNull();
                assertThat(found.getBody().getId()).isEqualTo(orderId);
                assertThat(found.getBody().getStatus()).isEqualTo("DRAFT");

                ResponseEntity<String> missing = restTemplate
                        .withBasicAuth("user", "password")
                        .getForEntity("/orders/" + Long.MAX_VALUE, String.class);

                assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        }

        @Test
        void shouldRejectUnauthenticatedOrderRead() {
                ResponseEntity<String> response = restTemplate.getForEntity("/orders/1", String.class);

                assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }

        @Test
        void shouldIgnoreEditsAfterSubmit() {
                Long orderId = createDraft("cliente@ejemplo.com");
                replaceLines(orderId, new CreateOrderRequest(List.of(
                        new CreateOrderItemRequest("patatas", 1)
                )));
                submit(orderId);

                ResponseEntity<String> response = replaceLines(orderId, new CreateOrderRequest(List.of(
                        new CreateOrderItemRequest("otro-producto", 9)
                )));

                assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
                assertThat(response.getBody()).contains("PENDING");
                assertThat(itemsOf(orderId)).extracting(item -> item.getId().getProductId())
                        .containsExactly("patatas");
                assertThat(itemsOf(orderId)).extracting(item -> item.getQuantity())
                        .containsExactly(1);
        }

        @Test
        void shouldRejectInvalidEmail() {
                ResponseEntity<String> response = restTemplate
                        .withBasicAuth("user", "password")
                        .postForEntity("/orders/drafts", new CreateDraftRequest(""), String.class);

                assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        }

        @Test
        void shouldReturnNotFoundForUnknownOrder() {
                CreateOrderRequest request = new CreateOrderRequest(List.of(
                        new CreateOrderItemRequest("patatas", 1)
                ));

                assertThat(replaceLines(Long.MAX_VALUE, request).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND);
                assertThat(submit(Long.MAX_VALUE).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND);
        }

        @Test
        void shouldRejectUnauthenticatedRequest() {
                ResponseEntity<String> response = restTemplate.postForEntity(
                        "/orders/drafts",
                        new CreateDraftRequest("cliente@ejemplo.com"),
                        String.class
                );

                assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }

        @Test
        void shouldGenerateServerSideRequestId() {
                HttpHeaders headers = new HttpHeaders();
                headers.set("X-Request-ID", "request-123");

                ResponseEntity<String> response = restTemplate
                        .withBasicAuth("user", "password")
                        .exchange(
                                "/orders/1",
                                HttpMethod.GET,
                                new HttpEntity<>(headers),
                                String.class
                        );

                String requestId = response.getHeaders().getFirst("X-Request-ID");
                assertThat(requestId).isNotBlank().isNotEqualTo("request-123");
                assertThat(java.util.UUID.fromString(requestId)).isNotNull();
        }

        private Long createDraft(String email) {
                ResponseEntity<Order> response = restTemplate
                        .withBasicAuth("user", "password")
                        .postForEntity("/orders/drafts", new CreateDraftRequest(email), Order.class);

                assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
                assertThat(response.getBody()).isNotNull();
                assertThat(response.getBody().getStatus()).isEqualTo("DRAFT");
                return response.getBody().getId();
        }

        private ResponseEntity<String> replaceLines(Long orderId, CreateOrderRequest request) {
                HttpHeaders headers = new HttpHeaders();
                headers.setContentType(MediaType.APPLICATION_JSON);

                return restTemplate
                        .withBasicAuth("user", "password")
                        .exchange(
                                "/orders/" + orderId,
                                HttpMethod.PUT,
                                new HttpEntity<>(request, headers),
                                String.class
                        );
        }

        private ResponseEntity<String> submit(Long orderId) {
                return restTemplate
                        .withBasicAuth("user", "password")
                        .postForEntity("/orders/" + orderId + "/submit", null, String.class);
        }

        private ResponseEntity<String> cancel(Long orderId) {
                return restTemplate
                        .withBasicAuth("user", "password")
                        .postForEntity("/orders/" + orderId + "/cancel", null, String.class);
        }

        private List<OutboxEvent> cancelledOutboxOf(Long orderId) {
                return outboxEventRepository.findAll().stream()
                        .filter(event -> orderId.equals(event.getOrderId()))
                        .filter(event -> "OrderCancelled".equals(event.getEventType()))
                        .toList();
        }

        private List<OrderItem> itemsOf(Long orderId) {
                return orderItemRepository.findAll().stream()
                        .filter(item -> orderId.equals(item.getId().getOrderId()))
                        .toList();
        }
}
