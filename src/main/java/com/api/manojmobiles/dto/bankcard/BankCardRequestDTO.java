package com.api.manojmobiles.dto.bankcard;

import com.api.manojmobiles.entity.enums.CardType;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BankCardRequestDTO {

    @NotBlank(message = "Card name is required")
    private String name;

    @NotBlank(message = "Bank code is required")
    private String bankCode;

    @NotNull(message = "Card type is required")
    private CardType cardType;

    private String imageUrl;

    private String tagline;

    private String allowedBinPrefixes;

    @Builder.Default
    private Integer displayOrder = 0;

    @Builder.Default
    @JsonProperty("isActive")
    private Boolean isActive = true;
}
