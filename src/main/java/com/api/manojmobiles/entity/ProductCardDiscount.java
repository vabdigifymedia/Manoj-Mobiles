package com.api.manojmobiles.entity;

import com.api.manojmobiles.entity.enums.DiscountType;
import jakarta.persistence.*;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import lombok.*;

import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(
    name = "product_card_discounts",
    uniqueConstraints = @UniqueConstraint(columnNames = {"product_id", "bank_card_id"})
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProductCardDiscount {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @NotNull
    @ManyToOne(fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "bank_card_id", nullable = false)
    private BankCard bankCard;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private DiscountType discountType;

    @NotNull
    @DecimalMin("0.0")
    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal discountValue;

    @DecimalMin("0.0")
    @Column(precision = 12, scale = 2)
    private BigDecimal maxDiscountAmount;

    @DecimalMin("0.0")
    @Column(precision = 12, scale = 2)
    private BigDecimal minOrderAmount;

    @Builder.Default
    @Column(nullable = false)
    private boolean isActive = true;
}
