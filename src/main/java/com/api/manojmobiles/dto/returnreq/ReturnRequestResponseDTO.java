package com.api.manojmobiles.dto.returnreq;

import com.api.manojmobiles.entity.enums.ReturnStatus;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Data
public class ReturnRequestResponseDTO {

    private UUID id;
    private UUID orderId;
    private String orderNumber;
    private String customerName;
    private String customerEmail;
    private String customerPhone;
    private UUID orderItemId;
    private String sku;
    private String productName;
    private String variantName;
    private Integer qty;
    private String reason;
    private ReturnStatus status;
    private BigDecimal refundAmount;
    private LocalDateTime requestedAt;
    private String adminNote;
    private Long returnShiprocketOrderId;
    private Long returnShiprocketShipmentId;
    private String returnAwbCode;
}
