package com.api.manojmobiles.dto.product;

import com.api.manojmobiles.dto.bankcard.ProductCardDiscountResponseDTO;
import com.api.manojmobiles.dto.protection.ProductProtectionPlanResponseDTO;
import lombok.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProductResponseDTO {
    private UUID id;
    private String name;
    private UUID brandId;
    private String brandName;
    private UUID categoryId;
    private String categoryName;
    private String description;
    private String status;
    private Integer warrantyMonths;
    private Integer returnPolicyDays;
    private Boolean isReturnable;
    private BigDecimal avgRating;
    private Integer totalReviews;
    private String slug;
    private String metaTitle;
    private String metaDescription;
    private String metaKeywords;
    private List<ProductVariantResponseDTO> variants;
    private List<HighlightResponseDTO> highlights;
    private List<ProductCardDiscountResponseDTO> cardDiscounts;
    private List<ProductProtectionPlanResponseDTO> protectionPlans;
}