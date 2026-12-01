package com.api.manojmobiles.dto.bankcard;

import com.api.manojmobiles.entity.enums.CardType;
import com.api.manojmobiles.entity.enums.DiscountType;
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
public class BestCardOfferSummaryDTO {

    private UUID bankCardId;
    private String cardName;
    private String bankCode;
    private CardType cardType;
    private String imageUrl;
    private DiscountType discountType;
    private BigDecimal discountValue;
    private BigDecimal maxDiscountAmount;
    private BigDecimal minOrderAmount;
    private BigDecimal estimatedDiscount;
}
