package com.api.manojmobiles.entity;

import com.api.manojmobiles.entity.enums.ProtectionActivationStatus;
import jakarta.persistence.*;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import lombok.*;
import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "order_items")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OrderItem {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_id")
    private Order order;

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "variant_id")
    private ProductVariant variant;

    @NotNull
    @Min(1)
    private Integer qty;

    @NotNull
    @DecimalMin("0.0")
    private BigDecimal price;

    @NotNull
    @DecimalMin("0.0")
    private BigDecimal subtotal;

    private UUID protectionPlanId;

    private String protectionPlanName;

    private String protectionPlanProvider;

    private String protectionPlanTenure;

    @DecimalMin("0.0")
    @Column(precision = 12, scale = 2)
    private BigDecimal protectionPlanPrice;

    private String protectionPolicyNumber;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    private ProtectionActivationStatus protectionActivationStatus = ProtectionActivationStatus.NONE;
}
