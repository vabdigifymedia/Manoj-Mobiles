package com.api.manojmobiles.dto.invoice;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InvoiceSettingRequestDTO {

    @NotBlank(message = "Legal business name is required")
    private String legalBusinessName;

    @Size(max = 20, message = "GSTIN must not exceed 20 characters")
    private String gstin;

    @NotBlank(message = "Invoice prefix is required")
    @Size(max = 16, message = "Invoice prefix must not exceed 16 characters")
    private String invoicePrefix;

    private String sellerState;

    private String storeAddress;

    private String supportPhone;

    private String supportEmail;

    @Builder.Default
    private Boolean pricesIncludeTax = true;

    private String termsAndConditions;
}
