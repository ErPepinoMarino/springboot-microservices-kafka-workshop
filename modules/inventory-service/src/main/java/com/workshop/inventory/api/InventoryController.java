package com.workshop.inventory.api;

import com.workshop.inventory.application.CreateStockRequest;
import com.workshop.inventory.application.InventoryService;
import com.workshop.inventory.application.StockMovementRequest;
import com.workshop.inventory.domain.Stock;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/inventory/stocks")
public class InventoryController {

    private final InventoryService inventoryService;

    public InventoryController(InventoryService inventoryService) {
        this.inventoryService = inventoryService;
    }

    @PostMapping
    public ResponseEntity<Stock> createStock(@Valid @RequestBody CreateStockRequest request) {
        Stock stock = inventoryService.createStock(request.getProductId(), request.getInitialQuantity());
        return ResponseEntity.status(HttpStatus.CREATED).body(stock);
    }

    @GetMapping
    public List<Stock> listStock() {
        return inventoryService.listStock();
    }

    @PostMapping("/{productId}/movements")
    public ResponseEntity<Stock> applyStockMovement(
            @PathVariable String productId,
            @Valid @RequestBody StockMovementRequest request
    ) {
        Stock stock = inventoryService.applyStockMovement(
                productId, request.getMovementType(), request.getQuantity());
        return ResponseEntity.ok(stock);
    }
}
