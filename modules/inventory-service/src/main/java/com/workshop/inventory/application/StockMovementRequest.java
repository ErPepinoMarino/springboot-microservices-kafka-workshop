package com.workshop.inventory.application;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Pattern;

public class StockMovementRequest {

    @NotBlank(message = "El tipo de movimiento es obligatorio")
    @Pattern(regexp = "entrada|salida", message = "El tipo de movimiento debe ser entrada o salida")
    private String movementType;

    @NotNull(message = "La cantidad es obligatoria")
    @Positive(message = "La cantidad debe ser mayor que cero")
    private Integer quantity;

    public StockMovementRequest() {
    }

    public StockMovementRequest(String movementType, Integer quantity) {
        this.movementType = movementType;
        this.quantity = quantity;
    }

    public String getMovementType() {
        return movementType;
    }

    public void setMovementType(String movementType) {
        this.movementType = movementType;
    }

    public Integer getQuantity() {
        return quantity;
    }

    public void setQuantity(Integer quantity) {
        this.quantity = quantity;
    }
}
