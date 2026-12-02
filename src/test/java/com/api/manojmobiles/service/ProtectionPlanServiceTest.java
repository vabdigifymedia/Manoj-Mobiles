package com.api.manojmobiles.service;

import com.api.manojmobiles.dto.protection.ProductProtectionPlanRequestDTO;
import com.api.manojmobiles.entity.Product;
import com.api.manojmobiles.entity.ProductProtectionPlan;
import com.api.manojmobiles.entity.ProductVariant;
import com.api.manojmobiles.entity.ProtectionPlan;
import com.api.manojmobiles.entity.enums.ProtectionPlanType;
import com.api.manojmobiles.entity.enums.ProtectionPricingType;
import com.api.manojmobiles.exception.BadRequestException;
import com.api.manojmobiles.repository.ProductProtectionPlanRepository;
import com.api.manojmobiles.repository.ProductRepository;
import com.api.manojmobiles.repository.ProductVariantRepository;
import com.api.manojmobiles.repository.ProtectionPlanRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ProtectionPlanServiceTest {

    @Mock
    private ProtectionPlanRepository protectionPlanRepository;

    @Mock
    private ProductProtectionPlanRepository productProtectionPlanRepository;

    @Mock
    private ProductRepository productRepository;

    @Mock
    private ProductVariantRepository productVariantRepository;

    @InjectMocks
    private ProtectionPlanService protectionPlanService;

    private UUID productId;
    private UUID variantId;
    private UUID planId;
    private Product product;
    private ProtectionPlan masterPlan;

    @BeforeEach
    void setUp() {
        productId = UUID.randomUUID();
        variantId = UUID.randomUUID();
        planId = UUID.randomUUID();

        product = Product.builder().id(productId).name("iPhone 16 Pro").build();
        masterPlan = ProtectionPlan.builder()
                .id(planId)
                .name("Screen Protection")
                .providerName("Onsitego")
                .planType(ProtectionPlanType.SCREEN_PROTECTION)
                .tenureLabel("1 Year")
                .tenureMonths(12)
                .defaultPricingType(ProtectionPricingType.PERCENT)
                .defaultPriceValue(new BigDecimal("8.00"))
                .isActive(true)
                .build();
    }

    @Test
    void resolveProtectionPlanForVariant_prefersVariantSpecificFlatRuleOverProductPercentRule() {
        ProductVariant variant = ProductVariant.builder().id(variantId).product(product).build();
        ProductProtectionPlan variantRule = ProductProtectionPlan.builder()
                .id(UUID.randomUUID())
                .product(product)
                .variant(variant)
                .protectionPlan(masterPlan)
                .pricingType(ProtectionPricingType.FLAT)
                .priceValue(new BigDecimal("13990.00"))
                .isActive(true)
                .build();

        when(productProtectionPlanRepository
                .findByVariantIdAndProtectionPlanIdAndIsActiveTrueAndProtectionPlanIsActiveTrue(variantId, planId))
                .thenReturn(Optional.of(variantRule));

        ProtectionPlanService.ResolvedProtectionPlan resolved = protectionPlanService
                .resolveProtectionPlanForVariant(productId, variantId, planId, new BigDecimal("119900.00"));

        assertNotNull(resolved);
        assertEquals(planId, resolved.protectionPlanId());
        assertEquals("Onsitego", resolved.protectionPlanProvider());
        assertEquals(new BigDecimal("13990.00"), resolved.protectionPlanPrice());
    }

    @Test
    void resolveProtectionPlanForVariant_fallsBackToProductLevelPercentRuleAndRounds() {
        ProductProtectionPlan productRule = ProductProtectionPlan.builder()
                .id(UUID.randomUUID())
                .product(product)
                .protectionPlan(masterPlan)
                .pricingType(ProtectionPricingType.PERCENT)
                .priceValue(new BigDecimal("12.50"))
                .isActive(true)
                .build();

        when(productProtectionPlanRepository
                .findByVariantIdAndProtectionPlanIdAndIsActiveTrueAndProtectionPlanIsActiveTrue(variantId, planId))
                .thenReturn(Optional.empty());
        when(productProtectionPlanRepository
                .findByProductIdAndVariantIsNullAndProtectionPlanIdAndIsActiveTrueAndProtectionPlanIsActiveTrue(
                        productId, planId))
                .thenReturn(Optional.of(productRule));

        // Math.round(79900 * 12.5 / 100) = Math.round(9987.5) = 9988
        ProtectionPlanService.ResolvedProtectionPlan resolved = protectionPlanService
                .resolveProtectionPlanForVariant(productId, variantId, planId, new BigDecimal("79900.00"));

        assertNotNull(resolved);
        assertEquals(new BigDecimal("9988.00"), resolved.protectionPlanPrice());
    }

    @Test
    void replaceProductProtectionPlans_rejectsDuplicateVariantPlanRule() {
        when(protectionPlanRepository.findById(planId)).thenReturn(Optional.of(masterPlan));

        ProductProtectionPlanRequestDTO rule = ProductProtectionPlanRequestDTO.builder()
                .protectionPlanId(planId)
                .pricingType(ProtectionPricingType.PERCENT)
                .priceValue(new BigDecimal("8.00"))
                .build();

        assertThrows(BadRequestException.class, () ->
                protectionPlanService.replaceProductProtectionPlans(product, List.of(rule, rule)));
        verify(productProtectionPlanRepository).deleteByProductId(productId);
    }
}
