package com.api.manojmobiles.dto.order;

import com.api.manojmobiles.entity.enums.DeliveryType;
import com.api.manojmobiles.entity.enums.PaymentMethod;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PlaceOrderRequestDTO {
    
    @NotNull(message = "Address ID is required")
    private UUID addressId;

    /** Optional payment method (defaults to ONLINE; COD is disabled). */
    private PaymentMethod paymentMethod;

    /** Optional: ignored when hyperlocal delivery is paused (auto-defaults to STANDARD). */
    private DeliveryType deliveryType;

    private String couponCode;

    private UUID bankCardId;

    private String cardBin;

    private String returnUrl;
}
