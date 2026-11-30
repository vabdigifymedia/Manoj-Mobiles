package com.api.manojmobiles.dto.order;

import com.api.manojmobiles.entity.enums.OrderStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OrderStatusHistoryDTO {
    private OrderStatus status;
    private LocalDateTime changedAt;
    private String note;
    private String updatedBy;
}
