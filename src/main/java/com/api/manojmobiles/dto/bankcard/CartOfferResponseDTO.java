package com.api.manojmobiles.dto.bankcard;

import com.api.manojmobiles.entity.enums.CardType;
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
public class CartOfferResponseDTO {

    private UUID bankCardId;
    private String name;
    private String bankCode;
    private CardType cardType;
    private String imageUrl;
    private String tagline;
    private boolean requiresBinCheck;
    private BigDecimal cartSubtotal;
    private BigDecimal discountAmount;
    private BigDecimal finalAmount;
}
