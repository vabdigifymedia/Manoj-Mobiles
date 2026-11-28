package com.api.manojmobiles.dto.shiprocket;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ShiprocketTrackingResponseDTO {
    private String awbCode;
    private String courierName;
    private String currentStatus;
    private String shipmentStatus;
    private String trackUrl;
    private String etd;
    private List<TrackingActivityDTO> activities;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TrackingActivityDTO {
        private String date;
        private String status;
        private String activity;
        private String location;
    }
}
