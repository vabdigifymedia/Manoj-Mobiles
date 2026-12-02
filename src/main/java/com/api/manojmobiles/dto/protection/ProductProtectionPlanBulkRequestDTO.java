package com.api.manojmobiles.dto.protection;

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
public class ProductProtectionPlanBulkRequestDTO {

    @Valid
    @NotNull(message = "protectionPlans list is required")
    @Builder.Default
    private List<ProductProtectionPlanRequestDTO> protectionPlans = new ArrayList<>();
}
