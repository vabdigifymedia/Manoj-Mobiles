package com.api.manojmobiles.dto.protection;

import com.api.manojmobiles.entity.enums.ProtectionActivationStatus;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UpdateOrderItemProtectionStatusRequestDTO {

    @NotNull(message = "Protection activation status is required")
    private ProtectionActivationStatus protectionActivationStatus;

    private String protectionPolicyNumber;
}
