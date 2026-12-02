package com.api.manojmobiles.dto.protection;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UpdateCartItemProtectionPlanRequestDTO {

    private UUID protectionPlanId;
}
