package com.api.manojmobiles.dto.bankcard;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CartOffersRequestDTO {

    @NotEmpty(message = "Cart items cannot be empty")
    @Valid
    private List<CartOfferItemRequestDTO> items;
}
