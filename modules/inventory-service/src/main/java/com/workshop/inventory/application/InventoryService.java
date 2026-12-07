package com.workshop.inventory.application;

import com.workshop.inventory.domain.ProcessedOrder;
import com.workshop.inventory.domain.ProcessedOrderRepository;
import com.workshop.inventory.domain.Stock;
import com.workshop.inventory.domain.StockMovement;
import com.workshop.inventory.domain.StockMovementRepository;
import com.workshop.inventory.domain.StockRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class InventoryService {

    private static final Logger log = LoggerFactory.getLogger(InventoryService.class);

    private final StockRepository stockRepository;
    private final StockMovementRepository stockMovementRepository;
    private final ProcessedOrderRepository processedOrderRepository;
    private final OutboxWriter outboxWriter;
    private final MeterRegistry meterRegistry;
    private final int maxStockQuantity;

    public InventoryService(StockRepository stockRepository,
                            StockMovementRepository stockMovementRepository,
                            ProcessedOrderRepository processedOrderRepository,
                            OutboxWriter outboxWriter,
                            MeterRegistry meterRegistry,
                            @Value("${inventory.stock.max-quantity}") int maxStockQuantity) {
        this.stockRepository = stockRepository;
        this.stockMovementRepository = stockMovementRepository;
        this.processedOrderRepository = processedOrderRepository;
        this.outboxWriter = outboxWriter;
        this.meterRegistry = meterRegistry;
        this.maxStockQuantity = maxStockQuantity;
    }

    @Transactional
    public Stock createStock(String productId, int initialQuantity) {
        if (productId == null || productId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "SKU vacío");
        }
        if (initialQuantity <= 0 || initialQuantity > maxStockQuantity) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El stock inicial debe estar entre 1 y " + maxStockQuantity);
        }
        if (stockRepository.existsById(productId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "SKU ya existe: " + productId);
        }

        Stock stock = new Stock(productId, initialQuantity);
        try {
            stockRepository.saveAndFlush(stock);
        } catch (DataIntegrityViolationException error) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "SKU ya existe: " + productId, error);
        }

        if (initialQuantity > 0) {
            stockMovementRepository.save(new StockMovement(productId, null, "entrada",
                    initialQuantity, Instant.now()));
        }
        log.info("SKU {} creado con stock inicial {}", productId, initialQuantity);
        return stock;
    }

    @Transactional(readOnly = true)
    public List<Stock> listStock() {
        return stockRepository.findAll();
    }

    @Transactional
    public Stock applyStockMovement(String productId, String movementType, int quantity) {
        if (productId == null || productId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "SKU vacío");
        }
        if (!"entrada".equals(movementType) && !"salida".equals(movementType)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Tipo de movimiento inválido: " + movementType);
        }
        if (quantity <= 0 || quantity > maxStockQuantity) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "La cantidad del movimiento debe estar entre 1 y " + maxStockQuantity);
        }

        Stock stock = stockRepository.findByIdForUpdate(productId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "SKU sin stock: " + productId));

        int availableQuantity = stock.getAvailableQuantity();
        if ("salida".equals(movementType)) {
            if (availableQuantity < quantity) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Stock insuficiente para " + productId);
            }
            stock.setAvailableQuantity(availableQuantity - quantity);
        } else {
            if (quantity > maxStockQuantity - availableQuantity) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "El movimiento excede el stock máximo de " + maxStockQuantity + " para " + productId);
            }
            stock.setAvailableQuantity(availableQuantity + quantity);
        }

        stockRepository.save(stock);
        stockMovementRepository.save(new StockMovement(productId, null, movementType, quantity, Instant.now()));
        log.info("Movimiento {} aplicado para {}: {} unidades", movementType, productId, quantity);
        return stock;
    }

    @Transactional
    public boolean reserveOrder(ReserveOrderRequest request) {
        Long orderId = request.orderId();
        if (orderId == null || request.lines() == null || request.lines().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Pedido sin líneas: " + orderId);
        }

        Set<String> seen = new LinkedHashSet<>();
        Set<String> duplicates = new LinkedHashSet<>();
        for (ReserveOrderRequest.ReserveOrderItemRequest line : request.lines()) {
            if (line.productId() == null || line.productId().isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "SKU vacío en el pedido: " + orderId);
            }
            if (line.quantity() <= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Cantidad no positiva para " + line.productId() + " en el pedido: " + orderId);
            }
            if (!seen.add(line.productId())) {
                duplicates.add(line.productId());
            }
        }
        if (!duplicates.isEmpty()) {
            log.warn("Pedido {} rechazado por SKUs repetidos: {}", orderId, duplicates);
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Productos repetidos en el pedido: " + String.join(", ", duplicates));
        }

        if (processedOrderRepository.insertIfAbsent(orderId, "RESERVED") == 0) {
            log.info("Pedido {} ya procesado o cancelado; se ignora la reentrega", orderId);
            return false;
        }

        // Orden fijo de SKUs para evitar deadlocks entre pedidos multilínea.
        List<ReserveOrderRequest.ReserveOrderItemRequest> lines = request.lines().stream()
                .sorted(Comparator.comparing(line -> line.productId()))
                .toList();

        Map<String, Stock> lockedStocks = new HashMap<>();
        for (ReserveOrderRequest.ReserveOrderItemRequest line : lines) {
            Stock stock = stockRepository.findByIdForUpdate(line.productId())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                            "SKU sin stock: " + line.productId()));
            lockedStocks.put(line.productId(), stock);
        }

        for (ReserveOrderRequest.ReserveOrderItemRequest line : lines) {
            Stock stock = lockedStocks.get(line.productId());
            if (stock.getAvailableQuantity() < line.quantity()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Stock insuficiente para " + line.productId() + " en el pedido: " + orderId);
            }
        }

        for (ReserveOrderRequest.ReserveOrderItemRequest line : lines) {
            Stock stock = lockedStocks.get(line.productId());
            stock.setAvailableQuantity(stock.getAvailableQuantity() - line.quantity());
            stockRepository.save(stock);
            stockMovementRepository.save(new StockMovement(line.productId(), orderId, "salida",
                    line.quantity(), Instant.now()));
        }

        log.info("Stock reservado para el pedido {}: {} líneas", orderId, lines.size());
        meterRegistry.counter("inventory.reserved").increment();
        return true;
    }

    @Transactional
    public void cancelOrder(Long orderId) {
        if (orderId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Pedido sin id");
        }

        if (processedOrderRepository.insertIfAbsent(orderId, "CANCELLED_UNNOTIFIED") == 1) {
            outboxWriter.recordInventoryCancelled(
                    orderId, new InventoryCancelledEvent(orderId, Instant.now()));
            meterRegistry.counter("inventory.cancelled").increment();
            return;
        }

        ProcessedOrder state = processedOrderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new IllegalStateException(
                        "Estado no encontrado para el pedido " + orderId));

        if (!"RESERVED".equals(state.getState())) {
            return;
        }

        releaseReservedStock(orderId);
        state.setState("CANCELLED_UNNOTIFIED");
        processedOrderRepository.save(state);
        outboxWriter.recordInventoryCancelled(
                orderId, new InventoryCancelledEvent(orderId, Instant.now()));
        meterRegistry.counter("inventory.cancelled").increment();
    }

    private void releaseReservedStock(Long orderId) {
        Map<String, Integer> quantities = new HashMap<>();
        for (StockMovement movement : stockMovementRepository.findByOrderIdAndMovementType(orderId, "salida")) {
            Integer current = quantities.get(movement.getProductId());
            quantities.put(movement.getProductId(),
                    current == null ? movement.getQuantity() : current + movement.getQuantity());
        }

        List<String> products = quantities.keySet().stream().sorted().toList();
        Map<String, Stock> lockedStocks = new HashMap<>();
        for (String productId : products) {
            Stock stock = stockRepository.findByIdForUpdate(productId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                            "SKU sin stock: " + productId));
            lockedStocks.put(productId, stock);
        }

        for (String productId : products) {
            int quantity = quantities.get(productId);
            Stock stock = lockedStocks.get(productId);
            stock.setAvailableQuantity(stock.getAvailableQuantity() + quantity);
            stockRepository.save(stock);
            stockMovementRepository.save(new StockMovement(
                    productId, orderId, "entrada", quantity, Instant.now()));
        }

        log.info("Stock liberado para el pedido {}: {} líneas", orderId, products.size());
    }
}