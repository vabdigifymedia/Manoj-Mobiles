package com.api.manojmobiles.dto.shiprocket;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ShiprocketServiceabilityResponseDTO {
    private String pickupPincode;
    private String deliveryPincode;
    private boolean serviceable;
    private boolean codAvailable;
    private Integer recommendedCourierId;
    private String recommendedCourierName;
    private BigDecimal lowestRate;
    private Integer estimatedDeliveryDays;
    private List<CourierOptionDTO> couriers;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CourierOptionDTO {
        private Integer courierCompanyId;
        private String courierName;
        private BigDecimal rate;
        private Integer estimatedDeliveryDays;
        private String etd;
        private boolean cod;
        private Double rating;
    }
}
