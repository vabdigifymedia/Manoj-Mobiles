package com.api.manojmobiles.dto.bankcard;

import com.api.manojmobiles.entity.enums.CardType;
import com.api.manojmobiles.entity.enums.DiscountType;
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
public class ProductCardDiscountResponseDTO {

    private UUID id;
    private UUID bankCardId;
    private String name;
    private String bankCode;
    private CardType cardType;
    private String imageUrl;
    private String tagline;
    private boolean requiresBinCheck;
    private DiscountType discountType;
    private BigDecimal discountValue;
    private BigDecimal maxDiscountAmount;
    private BigDecimal minOrderAmount;

    @JsonProperty("isActive")
    private boolean isActive;
}
