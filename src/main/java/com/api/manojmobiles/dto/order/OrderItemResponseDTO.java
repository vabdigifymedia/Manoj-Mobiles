package com.api.manojmobiles.dto.order;

import com.api.manojmobiles.entity.enums.ProtectionActivationStatus;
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
public class OrderItemResponseDTO {
    private UUID id;
    private UUID variantId;
    private String sku;
    private String variantName;
    private String productName;
    private String primaryImageUrl;
    private Integer qty;
    private BigDecimal price;
    private BigDecimal subtotal;
    private UUID protectionPlanId;
    private String protectionPlanName;
    private String protectionPlanProvider;
    private String protectionPlanTenure;
    private BigDecimal protectionPlanPrice;
    private String protectionPolicyNumber;
    private ProtectionActivationStatus protectionActivationStatus;
}