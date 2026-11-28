package com.api.manojmobiles.dto.shiprocket;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ShiprocketDispatchRequestDTO {
    /** Optional Shiprocket courier company ID. If null, Shiprocket auto-picks the best courier. */
    private Integer courierId;

    /** Optional override for warehouse pickup nickname configured in Shiprocket. */
    private String pickupLocation;

    /** Optional package dimensions (cm) & weight (kg); falls back to configured defaults. */
    private Double lengthCm;
    private Double breadthCm;
    private Double heightCm;
    private Double weightKg;

    @Builder.Default
    private Boolean assignAwb = true;

    @Builder.Default
    private Boolean schedulePickup = true;

    @Builder.Default
    private Boolean generateLabel = true;
}
