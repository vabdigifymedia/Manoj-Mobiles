package com.api.manojmobiles.dto.bankcard;

import com.api.manojmobiles.entity.enums.CardType;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BankCardResponseDTO {

    private UUID id;
    private String name;
    private String bankCode;
    private CardType cardType;
    private String imageUrl;
    private String tagline;
    private String allowedBinPrefixes;
    private int displayOrder;

    @JsonProperty("isActive")
    private boolean isActive;

    private boolean requiresBinCheck;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
