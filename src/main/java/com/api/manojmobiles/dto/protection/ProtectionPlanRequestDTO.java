package com.api.manojmobiles.dto.protection;

import com.api.manojmobiles.entity.enums.ProtectionPlanType;
import com.api.manojmobiles.entity.enums.ProtectionPricingType;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProtectionPlanRequestDTO {

    @NotBlank(message = "Protection plan name is required")
    private String name;

    @Builder.Default
    private String providerName = "Onsitego";

    private String providerLogoUrl;

    @NotNull(message = "Plan type is required")
    private ProtectionPlanType planType;

    @NotBlank(message = "Tenure label is required")
    private String tenureLabel;

    @Min(value = 1, message = "Tenure months must be at least 1")
    @Builder.Default
    private Integer tenureMonths = 12;

    private String coverageSummary;

    private String coPayInfo;

    @NotNull(message = "Default pricing type is required")
    private ProtectionPricingType defaultPricingType;

    @NotNull(message = "Default price value is required")
    @DecimalMin(value = "0.0", message = "Default price value must be non-negative")
    private BigDecimal defaultPriceValue;

    @Builder.Default
    private Integer displayOrder = 0;

    @Builder.Default
    @JsonProperty("isActive")
    private Boolean isActive = true;
}
