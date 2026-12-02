package com.api.manojmobiles.entity;

import jakarta.persistence.*;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.*;

import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "cart_item")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CartItem {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cart_id")
    private Cart cart;

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "variant_id")
    private ProductVariant variant;

    @NotNull
    @Min(1)
    private Integer qty;

    @NotNull
    @DecimalMin("0.0")
    private BigDecimal priceAtAdd;

    private UUID protectionPlanId;

    private String protectionPlanName;

    private String protectionPlanProvider;

    private String protectionPlanTenure;

    @DecimalMin("0.0")
    @Column(precision = 12, scale = 2)
    private BigDecimal protectionPlanPrice;
}
