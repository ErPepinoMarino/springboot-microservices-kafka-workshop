package com.workshop.inventory;

import com.workshop.inventory.application.InventoryService;
import com.workshop.inventory.application.ReserveOrderRequest;
import com.workshop.inventory.domain.Stock;
import java.sql.Connection;
import java.sql.Statement;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@SpringBootTest(properties = "outbox.relay.scheduling-enabled=false")
@Testcontainers
class InventoryServiceApplicationTests {

    @Container
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17")
            .withDatabaseName("workshop_inventory")
            .withUsername("workshop")
            .withPassword("workshop");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private InventoryService inventoryService;

    @Value("${inventory.stock.max-quantity}")
    private int maxStockQuantity;

    @BeforeEach
    void seedStock() {
        jdbcTemplate.update("INSERT INTO stock_disponible (product_id, available_quantity) VALUES (?, ?)",
                "P1", 10);
        jdbcTemplate.update("INSERT INTO stock_disponible (product_id, available_quantity) VALUES (?, ?)",
                "P2", 5);
    }

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM registro_ordenes");
        jdbcTemplate.update("DELETE FROM processed_order");
        jdbcTemplate.update("DELETE FROM stock_disponible");
    }

    @Test
    void shouldApplyInventoryMigrations() {
        Integer tables = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM information_schema.tables " +
                        "WHERE table_name IN ('stock_disponible', 'registro_ordenes')",
                Integer.class
        );

        assertThat(tables).isEqualTo(2);
    }

    @Test
    void shouldReserveAllLines() {
        inventoryService.reserveOrder(request(1L, item("P1", 2), item("P2", 3)));

        assertThat(stock("P1")).isEqualTo(8);
        assertThat(stock("P2")).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM registro_ordenes WHERE order_id = ?", 1L)).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM processed_order WHERE order_id = ?", 1L)).isEqualTo(1);
    }

    @Test
    void shouldApplyStockEntryAndPersistMovement() {
        inventoryService.applyStockMovement("P1", "entrada", 3);

        assertThat(stock("P1")).isEqualTo(13);
        assertThat(count("SELECT count(*) FROM registro_ordenes " +
                "WHERE product_id = ? AND order_id IS NULL AND tipo_de_movimiento = ? AND quantity = ?",
                "P1", "entrada", 3)).isEqualTo(1);
    }

    @Test
    void shouldApplyStockExitAndPersistMovement() {
        inventoryService.applyStockMovement("P1", "salida", 4);

        assertThat(stock("P1")).isEqualTo(6);
        assertThat(count("SELECT count(*) FROM registro_ordenes " +
                "WHERE product_id = ? AND order_id IS NULL AND tipo_de_movimiento = ? AND quantity = ?",
                "P1", "salida", 4)).isEqualTo(1);
    }

    @Test
    void shouldAllowStockExitToZero() {
        inventoryService.applyStockMovement("P1", "salida", 10);

        assertThat(stock("P1")).isZero();
        assertThat(count("SELECT count(*) FROM registro_ordenes " +
                "WHERE product_id = ? AND order_id IS NULL AND tipo_de_movimiento = ? AND quantity = ?",
                "P1", "salida", 10)).isEqualTo(1);
    }

    @Test
    void shouldRejectStockExitWhenQuantityExceedsAvailable() {
        assertThatThrownBy(() -> inventoryService.applyStockMovement("P1", "salida", 11))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Stock insuficiente")
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT));

        assertThat(stock("P1")).isEqualTo(10);
        assertThat(count("SELECT count(*) FROM registro_ordenes WHERE product_id = ?", "P1")).isZero();
    }

    @Test
    void shouldRejectInvalidStockMovementWithoutChanges() {
        assertThatThrownBy(() -> inventoryService.applyStockMovement("P1", "entrada", 0))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST));

        assertThatThrownBy(() -> inventoryService.applyStockMovement("P1", "entrada", maxStockQuantity + 1))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST));

        assertThatThrownBy(() -> inventoryService.applyStockMovement("P1", "ajuste", 1))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST));

        assertThat(stock("P1")).isEqualTo(10);
        assertThat(count("SELECT count(*) FROM registro_ordenes WHERE product_id = ?", "P1")).isZero();
    }

    @Test
    void shouldCreateStockAndRecordInitialEntry() {
        inventoryService.createStock("P3", maxStockQuantity);

        assertThat(stock("P3")).isEqualTo(maxStockQuantity);
        assertThat(count("SELECT count(*) FROM registro_ordenes " +
                "WHERE product_id = ? AND order_id IS NULL AND tipo_de_movimiento = ? AND quantity = ?",
                "P3", "entrada", maxStockQuantity)).isEqualTo(1);
    }

    @Test
    void shouldRejectZeroInitialStock() {
        assertThatThrownBy(() -> inventoryService.createStock("P4", 0))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST));

        assertThat(count("SELECT count(*) FROM stock_disponible WHERE product_id = ?", "P4")).isZero();
        assertThat(count("SELECT count(*) FROM registro_ordenes WHERE product_id = ?", "P4")).isZero();
    }

    @Test
    void shouldRejectDuplicateSkuWithoutChangingExistingStock() {
        assertThatThrownBy(() -> inventoryService.createStock("P1", 3))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT));

        assertThat(stock("P1")).isEqualTo(10);
        assertThat(count("SELECT count(*) FROM registro_ordenes WHERE product_id = ?", "P1")).isZero();
    }

    @Test
    void shouldRejectInitialStockOutsideConfiguredRange() {
        assertThatThrownBy(() -> inventoryService.createStock("P3", -1))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST));

        assertThatThrownBy(() -> inventoryService.createStock("P3", maxStockQuantity + 1))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST));

        assertThat(count("SELECT count(*) FROM stock_disponible WHERE product_id = ?", "P3")).isZero();
        assertThat(count("SELECT count(*) FROM registro_ordenes WHERE product_id = ?", "P3")).isZero();
    }

    @Test
    void shouldRejectStockEntryThatExceedsConfiguredMaximum() {
        inventoryService.createStock("P5", maxStockQuantity - 1);

        assertThatThrownBy(() -> inventoryService.applyStockMovement("P5", "entrada", 2))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT));

        assertThat(stock("P5")).isEqualTo(maxStockQuantity - 1);
        assertThat(count("SELECT count(*) FROM registro_ordenes WHERE product_id = ?", "P5")).isEqualTo(1);
    }

    @Test
    void shouldListAvailableStock() {
        assertThat(inventoryService.listStock())
                .extracting(Stock::getProductId)
                .containsExactlyInAnyOrder("P1", "P2");
    }

    @Test
    void shouldIgnoreRedelivery() {
        ReserveOrderRequest request = request(2L, item("P1", 4));

        inventoryService.reserveOrder(request);
        inventoryService.reserveOrder(request);

        assertThat(stock("P1")).isEqualTo(6);
        assertThat(count("SELECT count(*) FROM registro_ordenes WHERE order_id = ?", 2L)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM processed_order WHERE order_id = ?", 2L)).isEqualTo(1);
    }

    @Test
    void shouldIgnoreRedeliveryWithDifferentPayload() {
        inventoryService.reserveOrder(request(33L, item("P1", 2)));
        inventoryService.reserveOrder(request(33L, item("P1", 9), item("P2", 1)));

        assertThat(stock("P1")).isEqualTo(8);
        assertThat(stock("P2")).isEqualTo(5);
        assertThat(count("SELECT count(*) FROM registro_ordenes WHERE order_id = ?", 33L)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM processed_order WHERE order_id = ?", 33L)).isEqualTo(1);
    }

    @Test
    void shouldRetryAfterFailedReservation() {
        assertThatThrownBy(() -> inventoryService.reserveOrder(request(34L, item("P2", 99))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Stock insuficiente")
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT));

        assertThat(stock("P2")).isEqualTo(5);
        assertThat(count("SELECT count(*) FROM processed_order WHERE order_id = ?", 34L)).isZero();
        assertThat(count("SELECT count(*) FROM registro_ordenes WHERE order_id = ?", 34L)).isZero();

        inventoryService.reserveOrder(request(34L, item("P2", 3)));

        assertThat(stock("P2")).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM processed_order WHERE order_id = ?", 34L)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM registro_ordenes WHERE order_id = ?", 34L)).isEqualTo(1);
    }

    @Test
    void shouldRollbackEverythingWhenStockInsufficient() {
        assertThatThrownBy(() -> inventoryService.reserveOrder(request(3L, item("P1", 2), item("P2", 99))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Stock insuficiente");

        assertThat(stock("P1")).isEqualTo(10);
        assertThat(stock("P2")).isEqualTo(5);
        assertThat(count("SELECT count(*) FROM registro_ordenes WHERE order_id = ?", 3L)).isZero();
        assertThat(count("SELECT count(*) FROM processed_order WHERE order_id = ?", 3L)).isZero();
    }

    @Test
    void shouldRollbackWhenSkuDoesNotExist() {
        assertThatThrownBy(() -> inventoryService.reserveOrder(request(30L, item("P1", 2), item("PX", 1))))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND));

        assertThat(stock("P1")).isEqualTo(10);
        assertThat(count("SELECT count(*) FROM registro_ordenes WHERE order_id = ?", 30L)).isZero();
        assertThat(count("SELECT count(*) FROM processed_order WHERE order_id = ?", 30L)).isZero();
    }

    @Test
    void shouldReserveExactStockAndRejectNext() {
        inventoryService.reserveOrder(request(31L, item("P1", 10)));

        assertThat(stock("P1")).isZero();
        assertThat(count("SELECT count(*) FROM registro_ordenes WHERE order_id = ?", 31L)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM processed_order WHERE order_id = ?", 31L)).isEqualTo(1);

        assertThatThrownBy(() -> inventoryService.reserveOrder(request(32L, item("P1", 1))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Stock insuficiente")
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT));

        assertThat(stock("P1")).isZero();
        assertThat(count("SELECT count(*) FROM registro_ordenes WHERE order_id = ?", 32L)).isZero();
        assertThat(count("SELECT count(*) FROM processed_order WHERE order_id = ?", 32L)).isZero();
    }

    @Test
    void shouldRejectDuplicateSku() {
        assertThatThrownBy(() -> inventoryService.reserveOrder(request(4L, item("P1", 1), item("P1", 2))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Productos repetidos")
                .hasMessageContaining("P1")
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST));

        assertThat(stock("P1")).isEqualTo(10);
        assertThat(count("SELECT count(*) FROM registro_ordenes WHERE order_id = ?", 4L)).isZero();
        assertThat(count("SELECT count(*) FROM processed_order WHERE order_id = ?", 4L)).isZero();
    }

    @Test
    void shouldSerializeConcurrentReservationsForSameSku() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<HttpStatus> first = executor.submit(() -> reserveConcurrently(10L, ready, start));
            Future<HttpStatus> second = executor.submit(() -> reserveConcurrently(11L, ready, start));

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<HttpStatus> outcomes = Arrays.asList(
                    first.get(10, TimeUnit.SECONDS),
                    second.get(10, TimeUnit.SECONDS));

            assertThat(outcomes).hasSize(2).containsNull().contains(HttpStatus.CONFLICT);
            assertThat(stock("P1")).isEqualTo(4);
            assertThat(count("SELECT count(*) FROM registro_ordenes")).isEqualTo(1);
            assertThat(count("SELECT count(*) FROM processed_order")).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void shouldProcessConcurrentDeliveriesOfSameOrderOnce() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Throwable> first = executor.submit(() -> reserveAndCapture(
                    request(42L, item("P1", 2)), ready, start));
            Future<Throwable> second = executor.submit(() -> reserveAndCapture(
                    request(42L, item("P1", 2)), ready, start));

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            Throwable firstError = first.get(10, TimeUnit.SECONDS);
            Throwable secondError = second.get(10, TimeUnit.SECONDS);

            assertThat(firstError).isNull();
            assertThat(secondError).isNull();
            assertThat(stock("P1")).isEqualTo(8);
            assertThat(count("SELECT count(*) FROM registro_ordenes WHERE order_id = ?", 42L)).isEqualTo(1);
            assertThat(count("SELECT count(*) FROM processed_order WHERE order_id = ?", 42L)).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void shouldNotDeadlockWhenOrdersLockSameSkusInDifferentOrder() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Throwable> first = executor.submit(() -> reserveAndCapture(
                    request(40L, item("P2", 2), item("P1", 1)), ready, start));
            Future<Throwable> second = executor.submit(() -> reserveAndCapture(
                    request(41L, item("P1", 2), item("P2", 1)), ready, start));

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            assertThat(first.get(10, TimeUnit.SECONDS)).isNull();
            assertThat(second.get(10, TimeUnit.SECONDS)).isNull();

            assertThat(stock("P1")).isEqualTo(7);
            assertThat(stock("P2")).isEqualTo(2);
            assertThat(count("SELECT count(*) FROM registro_ordenes")).isEqualTo(4);
            assertThat(count("SELECT count(*) FROM processed_order")).isEqualTo(2);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void shouldTimeoutWhenStockRowIsLocked() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (Connection lockConnection = dataSource.getConnection()) {
            lockConnection.setAutoCommit(false);
            try {
                try (Statement statement = lockConnection.createStatement()) {
                    statement.execute(
                            "SELECT product_id FROM stock_disponible WHERE product_id = 'P1' FOR UPDATE");
                }

                Future<Throwable> result = executor.submit(() -> {
                    try {
                        inventoryService.reserveOrder(request(20L, item("P1", 1)));
                        return null;
                    } catch (Throwable error) {
                        return error;
                    }
                });

                Throwable error = result.get(10, TimeUnit.SECONDS);

                assertThat(error).isNotNull();
                assertThat(rootMessage(error)).containsIgnoringCase("lock timeout");
                assertThat(stock("P1")).isEqualTo(10);
                assertThat(count("SELECT count(*) FROM processed_order WHERE order_id = ?", 20L)).isZero();
                assertThat(count("SELECT count(*) FROM registro_ordenes WHERE order_id = ?", 20L)).isZero();
            } finally {
                lockConnection.rollback();
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidRequests")
    void shouldRejectInvalidRequest(String caseName, ReserveOrderRequest request) {
        assertThatThrownBy(() -> inventoryService.reserveOrder(request))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST));

        assertThat(stock("P1")).isEqualTo(10);
        assertThat(count("SELECT count(*) FROM registro_ordenes")).isZero();
        assertThat(count("SELECT count(*) FROM processed_order")).isZero();
    }

    static Stream<Arguments> invalidRequests() {
        return Stream.of(
                arguments("orderId nulo", new ReserveOrderRequest(null, List.of(item("P1", 1)))),
                arguments("pedido vacío", new ReserveOrderRequest(5L, List.of())),
                arguments("SKU nulo", new ReserveOrderRequest(6L, List.of(item(null, 1)))),
                arguments("SKU vacío", new ReserveOrderRequest(7L, List.of(item(" ", 1)))),
                arguments("cantidad cero", new ReserveOrderRequest(8L, List.of(item("P1", 0)))),
                arguments("cantidad negativa", new ReserveOrderRequest(9L, List.of(item("P1", -1))))
        );
    }

    private Throwable reserveAndCapture(ReserveOrderRequest request, CountDownLatch ready, CountDownLatch start)
            throws InterruptedException {
        ready.countDown();
        start.await();
        try {
            inventoryService.reserveOrder(request);
            return null;
        } catch (Throwable error) {
            return error;
        }
    }

    private HttpStatus reserveConcurrently(Long orderId, CountDownLatch ready, CountDownLatch start)
            throws InterruptedException {
        ready.countDown();
        start.await();
        try {
            inventoryService.reserveOrder(request(orderId, item("P1", 6)));
            return null;
        } catch (ResponseStatusException error) {
            return HttpStatus.valueOf(error.getStatusCode().value());
        }
    }

    private static String rootMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage();
    }

    private static ReserveOrderRequest request(Long orderId, ReserveOrderRequest.ReserveOrderItemRequest... lines) {
        return new ReserveOrderRequest(orderId, List.of(lines));
    }

    private static ReserveOrderRequest.ReserveOrderItemRequest item(String productId, int quantity) {
        return new ReserveOrderRequest.ReserveOrderItemRequest(productId, quantity);
    }

    private Integer stock(String productId) {
        return jdbcTemplate.queryForObject(
                "SELECT available_quantity FROM stock_disponible WHERE product_id = ?",
                Integer.class, productId);
    }

    private int count(String sql, Object... args) {
        Integer value = jdbcTemplate.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }
}
