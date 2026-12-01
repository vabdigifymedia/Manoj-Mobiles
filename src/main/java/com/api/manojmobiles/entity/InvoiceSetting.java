package com.api.manojmobiles.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "invoice_settings")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class InvoiceSetting {

    @Id
    private Long id;

    @Builder.Default
    @Column(nullable = false)
    private String legalBusinessName = "Manoj Mobiles";

    private String gstin;

    @Builder.Default
    @Column(nullable = false, length = 16)
    private String invoicePrefix = "INV";

    private String sellerState;

    @Column(columnDefinition = "TEXT")
    private String storeAddress;

    private String supportPhone;

    private String supportEmail;

    @Builder.Default
    @Column(nullable = false)
    private boolean pricesIncludeTax = true;

    @Column(columnDefinition = "TEXT")
    private String termsAndConditions;

    private LocalDateTime updatedAt;
}
