package com.api.manojmobiles.dto.bankcard;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProductCardDiscountBulkRequestDTO {

    @Valid
    @NotNull(message = "cardDiscounts list is required")
    @Builder.Default
    private List<ProductCardDiscountRequestDTO> cardDiscounts = new ArrayList<>();
}
