package com.api.manojmobiles.dto.product;

import com.api.manojmobiles.dto.bankcard.ProductCardDiscountRequestDTO;
import com.api.manojmobiles.dto.protection.ProductProtectionPlanRequestDTO;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class ProductRequestDTO {

    @NotBlank
    private String name;

    @NotNull
    private UUID brandId;

    @NotNull
    private UUID categoryId;

    private String description;

    @Min(0)
    private Integer warrantyMonths;

    @Min(0)
    private Integer returnPolicyDays;

    private Boolean isReturnable;

    private String slug;

    private String metaTitle;

    private String metaDescription;

    private String metaKeywords;

    @Valid
    private List<ProductCardDiscountRequestDTO> cardDiscounts;

    @Valid
    private List<ProductProtectionPlanRequestDTO> protectionPlans;
}