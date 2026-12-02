package com.api.manojmobiles.dto.invoice;

import com.api.manojmobiles.dto.address.AddressResponseDTO;
import com.api.manojmobiles.entity.enums.OrderStatus;
import com.api.manojmobiles.entity.enums.PaymentMethod;
import com.api.manojmobiles.entity.enums.PaymentStatus;
import com.api.manojmobiles.entity.enums.ProtectionActivationStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InvoiceResponseDTO {

    private UUID orderId;
    private String orderNumber;
    private String invoiceNumber;
    private LocalDateTime invoiceDate;
    private LocalDateTime placedAt;
    private OrderStatus orderStatus;

    private SellerInfoDTO seller;

    private String customerName;
    private String customerEmail;
    private String customerPhone;
    private AddressResponseDTO shippingAddress;
    private String placeOfSupply;
    private boolean interState;

    private List<InvoiceItemDTO> items;

    private BigDecimal deviceSubtotal;
    private BigDecimal protectionPlansSubtotal;
    private BigDecimal itemsSubtotal;
    private BigDecimal taxableSubtotal;
    private BigDecimal totalCgst;
    private BigDecimal totalSgst;
    private BigDecimal totalIgst;
    private BigDecimal totalTaxAmount;
    private BigDecimal gstAmount;
    private BigDecimal discountAmount;
    private UUID appliedBankCardId;
    private String appliedCardName;
    private BigDecimal deliveryCharge;
    private BigDecimal totalAmount;
    private BigDecimal amountPaid;

    private PaymentMethod paymentMethod;
    private PaymentStatus paymentStatus;
    private String txnId;
    private String pgTransactionId;
    private String paymentMode;
    private LocalDateTime paidAt;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SellerInfoDTO {
        private String legalBusinessName;
        private String gstin;
        private String sellerState;
        private String storeAddress;
        private String supportPhone;
        private String supportEmail;
        private boolean pricesIncludeTax;
        private String termsAndConditions;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InvoiceItemDTO {
        private UUID productId;
        private UUID variantId;
        private String productName;
        private String variantName;
        private String sku;
        private int qty;
        private BigDecimal mrp;
        private BigDecimal unitPrice;
        private BigDecimal lineTotal;
        private BigDecimal gstPercent;
        private BigDecimal taxableValue;
        private BigDecimal cgstAmount;
        private BigDecimal sgstAmount;
        private BigDecimal igstAmount;
        private BigDecimal taxAmount;
        private UUID protectionPlanId;
        private String protectionPlanName;
        private String protectionPlanProvider;
        private String protectionPlanTenure;
        private BigDecimal protectionPlanPrice;
        private BigDecimal protectionPlanTotal;
        private String protectionPolicyNumber;
        private ProtectionActivationStatus protectionActivationStatus;
    }
}
