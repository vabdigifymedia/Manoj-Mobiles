package com.api.manojmobiles.dto.bankcard;

import com.api.manojmobiles.entity.enums.DiscountType;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.DecimalMin;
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
public class ProductCardDiscountRequestDTO {

    @NotNull(message = "Bank card ID is required")
    private UUID bankCardId;

    @NotNull(message = "Discount type is required")
    private DiscountType discountType;

    @NotNull(message = "Discount value is required")
    @DecimalMin(value = "0.0", message = "Discount value must be non-negative")
    private BigDecimal discountValue;

    @DecimalMin(value = "0.0", message = "Max discount amount must be non-negative")
    private BigDecimal maxDiscountAmount;

    @DecimalMin(value = "0.0", message = "Min order amount must be non-negative")
    private BigDecimal minOrderAmount;

    @Builder.Default
    @JsonProperty("isActive")
    private Boolean isActive = true;
}
