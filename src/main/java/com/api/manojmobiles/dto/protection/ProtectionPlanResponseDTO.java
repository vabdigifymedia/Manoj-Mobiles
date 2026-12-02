package com.api.manojmobiles.dto.protection;

import com.api.manojmobiles.entity.enums.ProtectionPlanType;
import com.api.manojmobiles.entity.enums.ProtectionPricingType;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProtectionPlanResponseDTO {

    private UUID id;
    private String name;
    private String providerName;
    private String providerLogoUrl;
    private ProtectionPlanType planType;
    private String tenureLabel;
    private int tenureMonths;
    private String coverageSummary;
    private String coPayInfo;
    private ProtectionPricingType defaultPricingType;
    private BigDecimal defaultPriceValue;
    private int displayOrder;

    @JsonProperty("isActive")
    private boolean isActive;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
