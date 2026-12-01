package com.workshop.inventory.api;

import com.workshop.inventory.application.CreateStockRequest;
import com.workshop.inventory.application.StockMovementRequest;
import com.workshop.inventory.domain.Stock;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.kafka.listener.auto-startup=false",
                "outbox.relay.scheduling-enabled=false"
        }
)
@Testcontainers
@AutoConfigureTestRestTemplate
class InventoryControllerIntegrationTest {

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
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Value("${inventory.stock.max-quantity}")
    private int maxStockQuantity;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.update("DELETE FROM registro_ordenes");
        jdbcTemplate.update("DELETE FROM processed_order");
        jdbcTemplate.update("DELETE FROM stock_disponible");
    }

    @Test
    void shouldCreateListAndApplyStockMovementsOverHttp() {
        String productId = "HTTP-P1";

        var created = authenticated().postForEntity(
                "/inventory/stocks",
                new CreateStockRequest(productId, 5),
                Stock.class
        );

        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getBody()).isNotNull();
        assertThat(created.getBody().getAvailableQuantity()).isEqualTo(5);

        var listed = authenticated().getForEntity("/inventory/stocks", String.class);
        assertThat(listed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(listed.getBody()).contains(productId, "\"availableQuantity\":5");

        var entry = authenticated().postForEntity(
                "/inventory/stocks/" + productId + "/movements",
                new StockMovementRequest("entrada", 2),
                Stock.class
        );

        assertThat(entry.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(entry.getBody()).isNotNull();
        assertThat(entry.getBody().getAvailableQuantity()).isEqualTo(7);

        var exit = authenticated().postForEntity(
                "/inventory/stocks/" + productId + "/movements",
                new StockMovementRequest("salida", 3),
                Stock.class
        );

        assertThat(exit.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(exit.getBody()).isNotNull();
        assertThat(exit.getBody().getAvailableQuantity()).isEqualTo(4);
        assertThat(movementCount(productId, "entrada")).isEqualTo(2);
        assertThat(movementCount(productId, "salida")).isEqualTo(1);
    }

    @Test
    void shouldRejectUnauthenticatedRequests() {
        var response = restTemplate.getForEntity("/inventory/stocks", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void shouldRejectInvalidStockAndMovementInputs() {
        var zeroInitialStock = authenticated().postForEntity(
                "/inventory/stocks",
                new CreateStockRequest("HTTP-ZERO", 0),
                String.class
        );
        var overLimitInitialStock = authenticated().postForEntity(
                "/inventory/stocks",
                new CreateStockRequest("HTTP-OVER", maxStockQuantity + 1),
                String.class
        );

        assertThat(zeroInitialStock.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(overLimitInitialStock.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(stockCount("HTTP-ZERO")).isZero();
        assertThat(stockCount("HTTP-OVER")).isZero();

        authenticated().postForEntity(
                "/inventory/stocks",
                new CreateStockRequest("HTTP-P2", 5),
                Stock.class
        );
        var zeroMovement = authenticated().postForEntity(
                "/inventory/stocks/HTTP-P2/movements",
                new StockMovementRequest("entrada", 0),
                String.class
        );
        var invalidMovementType = authenticated().postForEntity(
                "/inventory/stocks/HTTP-P2/movements",
                new StockMovementRequest("ajuste", 1),
                String.class
        );

        assertThat(zeroMovement.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(invalidMovementType.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(stock("HTTP-P2")).isEqualTo(5);
        assertThat(movementCount("HTTP-P2", "salida")).isZero();
    }

    @Test
    void shouldRejectMissingRequiredQuantities() {
        var missingInitialQuantity = authenticated().postForEntity(
                "/inventory/stocks",
                Map.of("productId", "HTTP-MISSING"),
                String.class
        );

        assertThat(missingInitialQuantity.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(stockCount("HTTP-MISSING")).isZero();

        authenticated().postForEntity(
                "/inventory/stocks",
                new CreateStockRequest("HTTP-P5", 5),
                Stock.class
        );
        var missingMovementQuantity = authenticated().postForEntity(
                "/inventory/stocks/HTTP-P5/movements",
                Map.of("movementType", "entrada"),
                String.class
        );
        var missingMovementType = authenticated().postForEntity(
                "/inventory/stocks/HTTP-P5/movements",
                Map.of("quantity", 1),
                String.class
        );

        assertThat(missingMovementQuantity.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(missingMovementType.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(stock("HTTP-P5")).isEqualTo(5);
        assertThat(movementCount("HTTP-P5", "entrada")).isEqualTo(1);
        assertThat(movementCount("HTTP-P5", "salida")).isZero();
    }

    @Test
    void shouldRejectExitWhenStockIsInsufficient() {
        authenticated().postForEntity(
                "/inventory/stocks",
                new CreateStockRequest("HTTP-P3", 5),
                Stock.class
        );

        var response = authenticated().postForEntity(
                "/inventory/stocks/HTTP-P3/movements",
                new StockMovementRequest("salida", 6),
                String.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(stock("HTTP-P3")).isEqualTo(5);
        assertThat(movementCount("HTTP-P3", "entrada")).isEqualTo(1);
        assertThat(movementCount("HTTP-P3", "salida")).isZero();
    }

    @Test
    void shouldRejectEntryThatWouldExceedMaximumStock() {
        authenticated().postForEntity(
                "/inventory/stocks",
                new CreateStockRequest("HTTP-P4", maxStockQuantity),
                Stock.class
        );

        var response = authenticated().postForEntity(
                "/inventory/stocks/HTTP-P4/movements",
                new StockMovementRequest("entrada", 1),
                String.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(stock("HTTP-P4")).isEqualTo(maxStockQuantity);
        assertThat(movementCount("HTTP-P4", "entrada")).isEqualTo(1);
    }

    private TestRestTemplate authenticated() {
        return restTemplate.withBasicAuth("user", "password");
    }

    private int stock(String productId) {
        Integer quantity = jdbcTemplate.queryForObject(
                "SELECT available_quantity FROM stock_disponible WHERE product_id = ?",
                Integer.class,
                productId
        );
        return quantity == null ? 0 : quantity;
    }

    private int stockCount(String productId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM stock_disponible WHERE product_id = ?",
                Integer.class,
                productId
        );
        return count == null ? 0 : count;
    }

    private int movementCount(String productId, String movementType) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM registro_ordenes WHERE product_id = ? AND tipo_de_movimiento = ?",
                Integer.class,
                productId,
                movementType
        );
        return count == null ? 0 : count;
    }
}
