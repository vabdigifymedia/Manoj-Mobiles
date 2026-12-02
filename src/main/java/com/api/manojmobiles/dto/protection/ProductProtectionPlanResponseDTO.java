package com.api.manojmobiles.dto.protection;

import com.api.manojmobiles.entity.enums.ProtectionPlanType;
import com.api.manojmobiles.entity.enums.ProtectionPricingType;
import com.fasterxml.jackson.annotation.JsonProperty;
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
public class ProductProtectionPlanResponseDTO {

    private UUID id;
    private UUID protectionPlanId;
    private String name;
    private String providerName;
    private String providerLogoUrl;
    private ProtectionPlanType planType;
    private String tenureLabel;
    private int tenureMonths;
    private String coverageSummary;
    private String coPayInfo;
    private ProtectionPricingType pricingType;
    private BigDecimal priceValue;
    private UUID variantId;
    private String coPayNote;
    private String launchOfferBadge;

    @JsonProperty("isActive")
    private boolean isActive;
}
