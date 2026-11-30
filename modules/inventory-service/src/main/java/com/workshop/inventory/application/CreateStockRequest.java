package com.workshop.inventory.application;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public class CreateStockRequest {

    @NotBlank(message = "El SKU es obligatorio")
    private String productId;

    @NotNull(message = "El stock inicial es obligatorio")
    @Positive(message = "El stock inicial debe ser mayor que cero")
    private Integer initialQuantity;

    public CreateStockRequest() {
    }

    public CreateStockRequest(String productId, Integer initialQuantity) {
        this.productId = productId;
        this.initialQuantity = initialQuantity;
    }

    public String getProductId() {
        return productId;
    }

    public void setProductId(String productId) {
        this.productId = productId;
    }

    public Integer getInitialQuantity() {
        return initialQuantity;
    }

    public void setInitialQuantity(Integer initialQuantity) {
        this.initialQuantity = initialQuantity;
    }
}
