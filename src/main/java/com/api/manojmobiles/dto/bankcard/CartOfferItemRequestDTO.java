package com.api.manojmobiles.dto.bankcard;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CartOfferItemRequestDTO {

    @NotNull(message = "Product ID is required")
    private UUID productId;

    private UUID variantId;

    @Min(value = 1, message = "Quantity must be at least 1")
    private Integer qty;

    @NotNull(message = "Line total is required")
    @DecimalMin(value = "0.0", message = "Line total must be non-negative")
    private BigDecimal lineTotal;
}
