package com.api.manojmobiles.service;

import com.api.manojmobiles.dto.protection.*;
import com.api.manojmobiles.entity.Product;
import com.api.manojmobiles.entity.ProductProtectionPlan;
import com.api.manojmobiles.entity.ProductVariant;
import com.api.manojmobiles.entity.ProtectionPlan;
import com.api.manojmobiles.entity.enums.ProtectionPricingType;
import com.api.manojmobiles.exception.BadRequestException;
import com.api.manojmobiles.exception.ResourceNotFoundException;
import com.api.manojmobiles.repository.ProductProtectionPlanRepository;
import com.api.manojmobiles.repository.ProductRepository;
import com.api.manojmobiles.repository.ProductVariantRepository;
import com.api.manojmobiles.repository.ProtectionPlanRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ProtectionPlanService {

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private final ProtectionPlanRepository protectionPlanRepository;
    private final ProductProtectionPlanRepository productProtectionPlanRepository;
    private final ProductRepository productRepository;
    private final ProductVariantRepository productVariantRepository;

    // ==================== ADMIN MASTER PROTECTION PLANS ====================

    @Transactional(readOnly = true)
    public List<ProtectionPlanResponseDTO> getAllProtectionPlansForAdmin() {
        return protectionPlanRepository.findAllByOrderByDisplayOrderAscNameAsc().stream()
                .map(this::toProtectionPlanResponseDTO)
                .toList();
    }

    @Transactional
    @CacheEvict(value = "products", allEntries = true)
    public ProtectionPlanResponseDTO createProtectionPlan(ProtectionPlanRequestDTO request) {
        String trimmedName = request.getName().trim();
        if (protectionPlanRepository.existsByNameIgnoreCase(trimmedName)) {
            throw new BadRequestException("A protection plan with this name already exists: " + trimmedName);
        }
        String provider = (request.getProviderName() != null && !request.getProviderName().isBlank())
                ? request.getProviderName().trim()
                : "Onsitego";

        ProtectionPlan plan = ProtectionPlan.builder()
                .name(trimmedName)
                .providerName(provider)
                .providerLogoUrl(trimToNull(request.getProviderLogoUrl()))
                .planType(request.getPlanType())
                .tenureLabel(request.getTenureLabel().trim())
                .tenureMonths(request.getTenureMonths() != null ? request.getTenureMonths() : 12)
                .coverageSummary(trimToNull(request.getCoverageSummary()))
                .coPayInfo(trimToNull(request.getCoPayInfo()))
                .defaultPricingType(request.getDefaultPricingType())
                .defaultPriceValue(request.getDefaultPriceValue())
                .displayOrder(request.getDisplayOrder() != null ? request.getDisplayOrder() : 0)
                .isActive(request.getIsActive() == null || request.getIsActive())
                .build();
        return toProtectionPlanResponseDTO(protectionPlanRepository.save(plan));
    }

    @Transactional
    @CacheEvict(value = "products", allEntries = true)
    public ProtectionPlanResponseDTO updateProtectionPlan(UUID id, ProtectionPlanRequestDTO request) {
        ProtectionPlan plan = protectionPlanRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Protection plan not found with id: " + id));
        String trimmedName = request.getName().trim();
        if (protectionPlanRepository.existsByNameIgnoreCaseAndIdNot(trimmedName, id)) {
            throw new BadRequestException("A protection plan with this name already exists: " + trimmedName);
        }
        String provider = (request.getProviderName() != null && !request.getProviderName().isBlank())
                ? request.getProviderName().trim()
                : "Onsitego";

        plan.setName(trimmedName);
        plan.setProviderName(provider);
        plan.setProviderLogoUrl(trimToNull(request.getProviderLogoUrl()));
        plan.setPlanType(request.getPlanType());
        plan.setTenureLabel(request.getTenureLabel().trim());
        plan.setTenureMonths(request.getTenureMonths() != null ? request.getTenureMonths() : 12);
        plan.setCoverageSummary(trimToNull(request.getCoverageSummary()));
        plan.setCoPayInfo(trimToNull(request.getCoPayInfo()));
        plan.setDefaultPricingType(request.getDefaultPricingType());
        plan.setDefaultPriceValue(request.getDefaultPriceValue());
        plan.setDisplayOrder(request.getDisplayOrder() != null ? request.getDisplayOrder() : 0);
        if (request.getIsActive() != null) {
            plan.setActive(request.getIsActive());
        }
        return toProtectionPlanResponseDTO(protectionPlanRepository.save(plan));
    }

    @Transactional
    @CacheEvict(value = "products", allEntries = true)
    public ProtectionPlanResponseDTO toggleProtectionPlanStatus(UUID id) {
        ProtectionPlan plan = protectionPlanRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Protection plan not found with id: " + id));
        plan.setActive(!plan.isActive());
        return toProtectionPlanResponseDTO(protectionPlanRepository.save(plan));
    }

    @Transactional
    @CacheEvict(value = "products", allEntries = true)
    public void deleteProtectionPlan(UUID id) {
        ProtectionPlan plan = protectionPlanRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Protection plan not found with id: " + id));
        productProtectionPlanRepository.deleteByProtectionPlanId(id);
        protectionPlanRepository.delete(plan);
    }

    // ==================== PER-PRODUCT / PER-VARIANT PROTECTION PLANS ====================

    @Transactional(readOnly = true)
    public List<ProductProtectionPlanResponseDTO> getActiveProductProtectionPlans(UUID productId) {
        return productProtectionPlanRepository
                .findByProductIdAndIsActiveTrueAndProtectionPlanIsActiveTrueOrderByProtectionPlanDisplayOrderAscProtectionPlanNameAsc(productId)
                .stream()
                .map(this::toProductProtectionPlanResponseDTO)
                .toList();
    }

    @Transactional
    @CacheEvict(value = "products", allEntries = true)
    public List<ProductProtectionPlanResponseDTO> saveProductProtectionPlans(
            UUID productId, List<ProductProtectionPlanRequestDTO> requests) {
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new ResourceNotFoundException("Product not found with id: " + productId));
        return replaceProductProtectionPlans(product, requests);
    }

    @Transactional
    public List<ProductProtectionPlanResponseDTO> replaceProductProtectionPlans(
            Product product, List<ProductProtectionPlanRequestDTO> requests) {
        productProtectionPlanRepository.deleteByProductId(product.getId());
        if (requests == null || requests.isEmpty()) {
            return List.of();
        }

        record RuleKey(UUID variantId, UUID protectionPlanId) {}
        Set<RuleKey> seenKeys = new HashSet<>();
        List<ProductProtectionPlan> toSave = new ArrayList<>();

        for (ProductProtectionPlanRequestDTO req : requests) {
            RuleKey key = new RuleKey(req.getVariantId(), req.getProtectionPlanId());
            if (!seenKeys.add(key)) {
                throw new BadRequestException("Duplicate protection plan rule for variantId="
                        + req.getVariantId() + ", protectionPlanId=" + req.getProtectionPlanId());
            }
            if (req.getPricingType() == ProtectionPricingType.PERCENT
                    && req.getPriceValue().compareTo(HUNDRED) > 0) {
                throw new BadRequestException("Percentage protection price value cannot exceed 100");
            }

            ProtectionPlan masterPlan = protectionPlanRepository.findById(req.getProtectionPlanId())
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "Protection plan not found: " + req.getProtectionPlanId()));

            ProductVariant variant = null;
            if (req.getVariantId() != null) {
                variant = productVariantRepository.findById(req.getVariantId())
                        .orElseThrow(() -> new ResourceNotFoundException(
                                "Product variant not found: " + req.getVariantId()));
                if (variant.getProduct() == null || !variant.getProduct().getId().equals(product.getId())) {
                    throw new BadRequestException("Variant " + req.getVariantId()
                            + " does not belong to product " + product.getId());
                }
            }

            toSave.add(ProductProtectionPlan.builder()
                    .product(product)
                    .variant(variant)
                    .protectionPlan(masterPlan)
                    .pricingType(req.getPricingType())
                    .priceValue(req.getPriceValue())
                    .coPayNote(trimToNull(req.getCoPayNote()))
                    .launchOfferBadge(trimToNull(req.getLaunchOfferBadge()))
                    .isActive(req.getIsActive() == null || req.getIsActive())
                    .build());
        }

        return productProtectionPlanRepository.saveAll(toSave).stream()
                .map(this::toProductProtectionPlanResponseDTO)
                .toList();
    }

    // ==================== SERVER-SIDE PRICE RESOLUTION ====================

    /**
     * Resolves an active protection plan for the given product/variant and computes its unit price.
     * Variant-specific rule takes precedence over product-level (variantId IS NULL) rule.
     */
    @Transactional(readOnly = true)
    public ResolvedProtectionPlan resolveProtectionPlanForVariant(
            UUID productId, UUID variantId, UUID protectionPlanId, BigDecimal variantSellingPrice) {
        if (protectionPlanId == null) {
            return null;
        }
        if (productId == null || variantId == null || variantSellingPrice == null) {
            throw new BadRequestException("Product, variant, and selling price are required to resolve protection plan");
        }

        ProductProtectionPlan rule = productProtectionPlanRepository
                .findByVariantIdAndProtectionPlanIdAndIsActiveTrueAndProtectionPlanIsActiveTrue(variantId, protectionPlanId)
                .or(() -> productProtectionPlanRepository
                        .findByProductIdAndVariantIsNullAndProtectionPlanIdAndIsActiveTrueAndProtectionPlanIsActiveTrue(
                                productId, protectionPlanId))
                .orElseThrow(() -> new BadRequestException(
                        "Selected protection plan is not active or not configured for this product variant"));

        BigDecimal unitPrice = computeUnitPrice(rule.getPricingType(), rule.getPriceValue(), variantSellingPrice);
        ProtectionPlan master = rule.getProtectionPlan();

        return new ResolvedProtectionPlan(
                master.getId(),
                master.getName(),
                master.getProviderName(),
                master.getTenureLabel(),
                unitPrice
        );
    }

    public BigDecimal computeUnitPrice(
            ProtectionPricingType pricingType, BigDecimal priceValue, BigDecimal variantSellingPrice) {
        if (priceValue == null || pricingType == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        if (pricingType == ProtectionPricingType.FLAT) {
            return priceValue.setScale(2, RoundingMode.HALF_UP);
        }
        if (variantSellingPrice == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        return variantSellingPrice.multiply(priceValue)
                .divide(HUNDRED, 0, RoundingMode.HALF_UP)
                .setScale(2, RoundingMode.HALF_UP);
    }

    public ProtectionPlanResponseDTO toProtectionPlanResponseDTO(ProtectionPlan plan) {
        return ProtectionPlanResponseDTO.builder()
                .id(plan.getId())
                .name(plan.getName())
                .providerName(plan.getProviderName())
                .providerLogoUrl(plan.getProviderLogoUrl())
                .planType(plan.getPlanType())
                .tenureLabel(plan.getTenureLabel())
                .tenureMonths(plan.getTenureMonths())
                .coverageSummary(plan.getCoverageSummary())
                .coPayInfo(plan.getCoPayInfo())
                .defaultPricingType(plan.getDefaultPricingType())
                .defaultPriceValue(plan.getDefaultPriceValue())
                .displayOrder(plan.getDisplayOrder())
                .isActive(plan.isActive())
                .createdAt(plan.getCreatedAt())
                .updatedAt(plan.getUpdatedAt())
                .build();
    }

    public ProductProtectionPlanResponseDTO toProductProtectionPlanResponseDTO(ProductProtectionPlan rule) {
        ProtectionPlan master = rule.getProtectionPlan();
        return ProductProtectionPlanResponseDTO.builder()
                .id(rule.getId())
                .protectionPlanId(master.getId())
                .name(master.getName())
                .providerName(master.getProviderName())
                .providerLogoUrl(master.getProviderLogoUrl())
                .planType(master.getPlanType())
                .tenureLabel(master.getTenureLabel())
                .tenureMonths(master.getTenureMonths())
                .coverageSummary(master.getCoverageSummary())
                .coPayInfo(master.getCoPayInfo())
                .pricingType(rule.getPricingType())
                .priceValue(rule.getPriceValue())
                .variantId(rule.getVariant() != null ? rule.getVariant().getId() : null)
                .coPayNote(rule.getCoPayNote())
                .launchOfferBadge(rule.getLaunchOfferBadge())
                .isActive(rule.isActive())
                .build();
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public record ResolvedProtectionPlan(
            UUID protectionPlanId,
            String protectionPlanName,
            String protectionPlanProvider,
            String protectionPlanTenure,
            BigDecimal protectionPlanPrice
    ) {}
}
