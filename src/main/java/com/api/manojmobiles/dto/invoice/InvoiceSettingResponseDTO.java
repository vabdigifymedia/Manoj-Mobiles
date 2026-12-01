package com.api.manojmobiles.dto.invoice;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InvoiceSettingResponseDTO {

    private String legalBusinessName;
    private String gstin;
    private String invoicePrefix;
    private String sellerState;
    private String storeAddress;
    private String supportPhone;
    private String supportEmail;
    private boolean pricesIncludeTax;
    private String termsAndConditions;
    private LocalDateTime updatedAt;
}
