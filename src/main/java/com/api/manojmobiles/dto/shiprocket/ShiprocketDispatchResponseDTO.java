package com.api.manojmobiles.dto.shiprocket;

import com.api.manojmobiles.entity.enums.OrderStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ShiprocketDispatchResponseDTO {
    private UUID orderId;
    private String orderNumber;
    private Long shiprocketOrderId;
    private Long shiprocketShipmentId;
    private String awbCode;
    private String courierPartner;
    private String labelUrl;
    private String courierTrackingUrl;
    private boolean pickupScheduled;
    private OrderStatus orderStatus;
    private String shiprocketStatus;
    private String message;
}
