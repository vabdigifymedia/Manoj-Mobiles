package com.api.manojmobiles.dto.protection;

import com.api.manojmobiles.entity.enums.ProtectionPricingType;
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
public class ProductProtectionPlanRequestDTO {

    private UUID variantId;

    @NotNull(message = "Protection plan ID is required")
    private UUID protectionPlanId;

    @NotNull(message = "Pricing type is required")
    private ProtectionPricingType pricingType;

    @NotNull(message = "Price value is required")
    @DecimalMin(value = "0.0", message = "Price value must be non-negative")
    private BigDecimal priceValue;

    private String coPayNote;

    private String launchOfferBadge;

    @Builder.Default
    @JsonProperty("isActive")
    private Boolean isActive = true;
}
