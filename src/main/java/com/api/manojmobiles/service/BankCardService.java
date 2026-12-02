package com.api.manojmobiles.service;

import com.api.manojmobiles.dto.bankcard.*;
import com.api.manojmobiles.entity.BankCard;
import com.api.manojmobiles.entity.Product;
import com.api.manojmobiles.entity.ProductCardDiscount;
import com.api.manojmobiles.entity.ProductVariant;
import com.api.manojmobiles.entity.enums.CardType;
import com.api.manojmobiles.entity.enums.DiscountType;
import com.api.manojmobiles.exception.BadRequestException;
import com.api.manojmobiles.exception.ResourceNotFoundException;
import com.api.manojmobiles.repository.BankCardRepository;
import com.api.manojmobiles.repository.ProductCardDiscountRepository;
import com.api.manojmobiles.repository.ProductRepository;
import com.api.manojmobiles.repository.ProductVariantRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class BankCardService {

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private final BankCardRepository bankCardRepository;
    private final ProductCardDiscountRepository productCardDiscountRepository;
    private final ProductRepository productRepository;
    private final ProductVariantRepository productVariantRepository;

    // ==================== ADMIN BANK CARD CATALOG ====================

    @Transactional(readOnly = true)
    public List<BankCardResponseDTO> getAllBankCardsForAdmin() {
        return bankCardRepository.findAllByOrderByDisplayOrderAscNameAsc().stream()
                .map(this::toBankCardResponseDTO)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<BankCardResponseDTO> getActiveBankCards() {
        return bankCardRepository.findByIsActiveTrueOrderByDisplayOrderAscNameAsc().stream()
                .map(this::toBankCardResponseDTO)
                .toList();
    }

    @Transactional
    @CacheEvict(value = "products", allEntries = true)
    public BankCardResponseDTO createBankCard(BankCardRequestDTO request) {
        String trimmedName = request.getName().trim();
        if (bankCardRepository.existsByNameIgnoreCase(trimmedName)) {
            throw new BadRequestException("A bank card with this name already exists: " + trimmedName);
        }
        BankCard card = BankCard.builder()
                .name(trimmedName)
                .bankCode(request.getBankCode().trim().toUpperCase(Locale.ROOT))
                .cardType(request.getCardType())
                .imageUrl(trimToNull(request.getImageUrl()))
                .tagline(trimToNull(request.getTagline()))
                .allowedBinPrefixes(normalizeBinPrefixes(request.getAllowedBinPrefixes()))
                .displayOrder(request.getDisplayOrder() != null ? request.getDisplayOrder() : 0)
                .isActive(request.getIsActive() == null || request.getIsActive())
                .build();
        return toBankCardResponseDTO(bankCardRepository.save(card));
    }

    @Transactional
    @CacheEvict(value = "products", allEntries = true)
    public BankCardResponseDTO updateBankCard(UUID id, BankCardRequestDTO request) {
        BankCard card = bankCardRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Bank card not found with id: " + id));
        String trimmedName = request.getName().trim();
        if (bankCardRepository.existsByNameIgnoreCaseAndIdNot(trimmedName, id)) {
            throw new BadRequestException("A bank card with this name already exists: " + trimmedName);
        }
        card.setName(trimmedName);
        card.setBankCode(request.getBankCode().trim().toUpperCase(Locale.ROOT));
        card.setCardType(request.getCardType());
        card.setImageUrl(trimToNull(request.getImageUrl()));
        card.setTagline(trimToNull(request.getTagline()));
        card.setAllowedBinPrefixes(normalizeBinPrefixes(request.getAllowedBinPrefixes()));
        card.setDisplayOrder(request.getDisplayOrder() != null ? request.getDisplayOrder() : 0);
        if (request.getIsActive() != null) {
            card.setActive(request.getIsActive());
        }
        return toBankCardResponseDTO(bankCardRepository.save(card));
    }

    @Transactional
    @CacheEvict(value = "products", allEntries = true)
    public BankCardResponseDTO toggleBankCardStatus(UUID id) {
        BankCard card = bankCardRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Bank card not found with id: " + id));
        card.setActive(!card.isActive());
        return toBankCardResponseDTO(bankCardRepository.save(card));
    }

    @Transactional
    @CacheEvict(value = "products", allEntries = true)
    public void deleteBankCard(UUID id) {
        BankCard card = bankCardRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Bank card not found with id: " + id));
        productCardDiscountRepository.deleteByBankCardId(id);
        bankCardRepository.delete(card);
    }

    // ==================== PER-PRODUCT CARD DISCOUNTS ====================

    @Transactional(readOnly = true)
    public List<ProductCardDiscountResponseDTO> getActiveProductCardDiscounts(UUID productId) {
        return productCardDiscountRepository
                .findByProductIdAndIsActiveTrueAndBankCardIsActiveTrueOrderByBankCardDisplayOrderAscBankCardNameAsc(productId)
                .stream()
                .map(this::toProductCardDiscountResponseDTO)
                .toList();
    }

    @Transactional
    @CacheEvict(value = "products", allEntries = true)
    public List<ProductCardDiscountResponseDTO> saveProductCardDiscounts(
            UUID productId, List<ProductCardDiscountRequestDTO> requests) {
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new ResourceNotFoundException("Product not found with id: " + productId));
        return replaceProductCardDiscounts(product, requests);
    }

    /**
     * Replaces all card discount rules configured for a product inside an active transaction.
     */
    @Transactional
    public List<ProductCardDiscountResponseDTO> replaceProductCardDiscounts(
            Product product, List<ProductCardDiscountRequestDTO> requests) {
        productCardDiscountRepository.deleteByProductId(product.getId());
        if (requests == null || requests.isEmpty()) {
            return List.of();
        }

        Set<UUID> seenCardIds = new HashSet<>();
        List<ProductCardDiscount> toSave = new ArrayList<>();
        for (ProductCardDiscountRequestDTO req : requests) {
            if (!seenCardIds.add(req.getBankCardId())) {
                throw new BadRequestException("Duplicate bankCardId in product card discounts: " + req.getBankCardId());
            }
            if (req.getDiscountType() == DiscountType.PERCENT
                    && req.getDiscountValue().compareTo(HUNDRED) > 0) {
                throw new BadRequestException("Percentage discount value cannot exceed 100");
            }
            BankCard bankCard = bankCardRepository.findById(req.getBankCardId())
                    .orElseThrow(() -> new ResourceNotFoundException("Bank card not found: " + req.getBankCardId()));

            toSave.add(ProductCardDiscount.builder()
                    .product(product)
                    .bankCard(bankCard)
                    .discountType(req.getDiscountType())
                    .discountValue(req.getDiscountValue())
                    .maxDiscountAmount(req.getMaxDiscountAmount())
                    .minOrderAmount(req.getMinOrderAmount())
                    .isActive(req.getIsActive() == null || req.getIsActive())
                    .build());
        }

        return productCardDiscountRepository.saveAll(toSave).stream()
                .map(this::toProductCardDiscountResponseDTO)
                .toList();
    }

    // ==================== CART & CHECKOUT OFFER CALCULATION ====================

    @Transactional(readOnly = true)
    public List<CartOfferResponseDTO> calculateCartOffers(CartOffersRequestDTO request) {
        if (request == null || request.getItems() == null || request.getItems().isEmpty()) {
            return List.of();
        }

        Set<UUID> variantIds = request.getItems().stream()
                .map(CartOfferItemRequestDTO::getVariantId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        Map<UUID, ProductVariant> variantsById = variantIds.isEmpty()
                ? Map.of()
                : productVariantRepository.findAllById(variantIds).stream()
                        .collect(Collectors.toMap(ProductVariant::getId, v -> v));

        Map<UUID, BigDecimal> productSubtotals = new LinkedHashMap<>();
        BigDecimal cartSubtotal = BigDecimal.ZERO;
        for (CartOfferItemRequestDTO item : request.getItems()) {
            ProductVariant resolvedVariant = null;
            UUID resolvedProductId = item.getProductId();

            if (item.getVariantId() != null) {
                resolvedVariant = variantsById.get(item.getVariantId());
                if (resolvedVariant == null) {
                    throw new ResourceNotFoundException("Product variant not found: " + item.getVariantId());
                }
                if (resolvedVariant.getProduct() != null) {
                    resolvedProductId = resolvedVariant.getProduct().getId();
                }
            }

            if (resolvedProductId == null) {
                throw new BadRequestException("Each cart item must provide variantId or productId");
            }

            // Strictly compute card-discountable amount from device selling price * qty
            // so attached protection plan add-ons are never discounted.
            BigDecimal deviceLineTotal;
            if (resolvedVariant != null
                    && resolvedVariant.getSellingPrice() != null
                    && item.getQty() != null
                    && item.getQty() > 0) {
                deviceLineTotal = resolvedVariant.getSellingPrice().multiply(BigDecimal.valueOf(item.getQty()));
            } else if (item.getLineTotal() != null) {
                deviceLineTotal = item.getLineTotal();
            } else {
                throw new BadRequestException("lineTotal is required when variantId/qty are omitted");
            }

            productSubtotals.merge(resolvedProductId, deviceLineTotal, BigDecimal::add);
            cartSubtotal = cartSubtotal.add(deviceLineTotal);
        }

        if (productSubtotals.isEmpty()) {
            return List.of();
        }

        List<ProductCardDiscount> allMatchingDiscounts =
                productCardDiscountRepository.findByProductIdInAndIsActiveTrueAndBankCardIsActiveTrue(productSubtotals.keySet());

        Map<UUID, List<ProductCardDiscount>> discountsByCardId = allMatchingDiscounts.stream()
                .collect(Collectors.groupingBy(d -> d.getBankCard().getId()));

        List<CartOfferResponseDTO> offers = new ArrayList<>();
        for (List<ProductCardDiscount> cardDiscounts : discountsByCardId.values()) {
            BankCard card = cardDiscounts.get(0).getBankCard();
            BigDecimal totalDiscount = computeTotalDiscountForCard(cardDiscounts, productSubtotals, cartSubtotal);
            if (totalDiscount.compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal finalAmount = cartSubtotal.subtract(totalDiscount).max(BigDecimal.ZERO)
                        .setScale(2, RoundingMode.HALF_UP);
                offers.add(CartOfferResponseDTO.builder()
                        .bankCardId(card.getId())
                        .name(card.getName())
                        .bankCode(card.getBankCode())
                        .cardType(card.getCardType())
                        .imageUrl(card.getImageUrl())
                        .tagline(card.getTagline())
                        .requiresBinCheck(requiresBinCheck(card))
                        .cartSubtotal(cartSubtotal.setScale(2, RoundingMode.HALF_UP))
                        .discountAmount(totalDiscount)
                        .finalAmount(finalAmount)
                        .build());
            }
        }

        offers.sort(Comparator.comparing(CartOfferResponseDTO::getDiscountAmount).reversed()
                .thenComparing(CartOfferResponseDTO::getName));
        return offers;
    }

    /**
     * Validates the chosen bank card (and BIN if configured) and computes the exact server-side
     * discount across the customer's cart items.
     */
    @Transactional(readOnly = true)
    public AppliedCardDiscountResult applyBankCardDiscount(
            UUID bankCardId,
            String cardBin,
            Map<UUID, BigDecimal> productSubtotals,
            BigDecimal cartSubtotal) {

        BankCard bankCard = bankCardRepository.findById(bankCardId)
                .orElseThrow(() -> new ResourceNotFoundException("Bank card not found with id: " + bankCardId));
        if (!bankCard.isActive()) {
            throw new BadRequestException("Selected bank card offer is no longer active");
        }

        validateCardBinIfRequired(bankCard, cardBin);

        List<ProductCardDiscount> discounts = productCardDiscountRepository
                .findByBankCardIdAndProductIdInAndIsActiveTrue(bankCardId, productSubtotals.keySet());

        BigDecimal totalDiscount = computeTotalDiscountForCard(discounts, productSubtotals, cartSubtotal);
        if (totalDiscount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BadRequestException("Selected bank card offer is not eligible for the items in your cart");
        }

        return new AppliedCardDiscountResult(
                bankCard.getId(),
                bankCard.getName(),
                bankCard.getCardType(),
                bankCard.getImageUrl(),
                totalDiscount
        );
    }

    public BestCardOfferSummaryDTO findBestOfferForProduct(
            List<ProductCardDiscount> activeDiscounts, BigDecimal referencePrice) {
        if (activeDiscounts == null || activeDiscounts.isEmpty() || referencePrice == null) {
            return null;
        }
        BestCardOfferSummaryDTO best = null;
        for (ProductCardDiscount d : activeDiscounts) {
            if (!d.isActive() || d.getBankCard() == null || !d.getBankCard().isActive()) {
                continue;
            }
            BigDecimal est = computeProductDiscount(d, referencePrice);
            if (est.compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }
            if (best == null || est.compareTo(best.getEstimatedDiscount()) > 0) {
                BankCard card = d.getBankCard();
                best = BestCardOfferSummaryDTO.builder()
                        .bankCardId(card.getId())
                        .cardName(card.getName())
                        .bankCode(card.getBankCode())
                        .cardType(card.getCardType())
                        .imageUrl(card.getImageUrl())
                        .discountType(d.getDiscountType())
                        .discountValue(d.getDiscountValue())
                        .maxDiscountAmount(d.getMaxDiscountAmount())
                        .minOrderAmount(d.getMinOrderAmount())
                        .estimatedDiscount(est)
                        .build();
            }
        }
        return best;
    }

    // ==================== SHARED CALCULATION & MAPPING HELPERS ====================

    private BigDecimal computeTotalDiscountForCard(
            List<ProductCardDiscount> cardDiscounts,
            Map<UUID, BigDecimal> productSubtotals,
            BigDecimal cartSubtotal) {
        BigDecimal totalDiscount = BigDecimal.ZERO;
        for (ProductCardDiscount rule : cardDiscounts) {
            BigDecimal productSubtotal = productSubtotals.get(rule.getProduct().getId());
            if (productSubtotal == null || productSubtotal.compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }
            totalDiscount = totalDiscount.add(computeProductDiscount(rule, productSubtotal));
        }
        if (cartSubtotal != null) {
            totalDiscount = totalDiscount.min(cartSubtotal);
        }
        return totalDiscount.max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
    }

    public BigDecimal computeProductDiscount(ProductCardDiscount rule, BigDecimal eligibleSubtotal) {
        if (eligibleSubtotal == null || eligibleSubtotal.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        if (rule.getMinOrderAmount() != null && eligibleSubtotal.compareTo(rule.getMinOrderAmount()) < 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }

        BigDecimal rawDiscount;
        if (rule.getDiscountType() == DiscountType.FLAT) {
            rawDiscount = rule.getDiscountValue();
        } else {
            rawDiscount = eligibleSubtotal.multiply(rule.getDiscountValue())
                    .divide(HUNDRED, 2, RoundingMode.HALF_UP);
            if (rule.getMaxDiscountAmount() != null) {
                rawDiscount = rawDiscount.min(rule.getMaxDiscountAmount());
            }
        }

        return rawDiscount.min(eligibleSubtotal).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
    }

    private void validateCardBinIfRequired(BankCard bankCard, String cardBin) {
        List<String> prefixes = parseBinPrefixes(bankCard.getAllowedBinPrefixes());
        if (prefixes.isEmpty()) {
            return;
        }
        if (cardBin == null || cardBin.trim().length() < 6) {
            throw new BadRequestException("Please enter the first 6 digits (BIN) of your " + bankCard.getName() + " to apply this offer");
        }
        String normalizedBin = cardBin.trim();
        if (!normalizedBin.matches("^\\d{6,}$")) {
            throw new BadRequestException("Card BIN must contain at least 6 numeric digits");
        }
        boolean matched = prefixes.stream().anyMatch(normalizedBin::startsWith);
        if (!matched) {
            throw new BadRequestException("Entered card BIN is not eligible for the " + bankCard.getName() + " offer");
        }
    }

    public BankCardResponseDTO toBankCardResponseDTO(BankCard card) {
        return BankCardResponseDTO.builder()
                .id(card.getId())
                .name(card.getName())
                .bankCode(card.getBankCode())
                .cardType(card.getCardType())
                .imageUrl(card.getImageUrl())
                .tagline(card.getTagline())
                .allowedBinPrefixes(card.getAllowedBinPrefixes())
                .displayOrder(card.getDisplayOrder())
                .isActive(card.isActive())
                .requiresBinCheck(requiresBinCheck(card))
                .createdAt(card.getCreatedAt())
                .updatedAt(card.getUpdatedAt())
                .build();
    }

    public ProductCardDiscountResponseDTO toProductCardDiscountResponseDTO(ProductCardDiscount discount) {
        BankCard card = discount.getBankCard();
        return ProductCardDiscountResponseDTO.builder()
                .id(discount.getId())
                .bankCardId(card.getId())
                .name(card.getName())
                .bankCode(card.getBankCode())
                .cardType(card.getCardType())
                .imageUrl(card.getImageUrl())
                .tagline(card.getTagline())
                .requiresBinCheck(requiresBinCheck(card))
                .discountType(discount.getDiscountType())
                .discountValue(discount.getDiscountValue())
                .maxDiscountAmount(discount.getMaxDiscountAmount())
                .minOrderAmount(discount.getMinOrderAmount())
                .isActive(discount.isActive())
                .build();
    }

    private boolean requiresBinCheck(BankCard card) {
        return !parseBinPrefixes(card.getAllowedBinPrefixes()).isEmpty();
    }

    private List<String> parseBinPrefixes(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    private String normalizeBinPrefixes(String raw) {
        List<String> prefixes = parseBinPrefixes(raw);
        if (prefixes.isEmpty()) {
            return null;
        }
        return String.join(",", prefixes);
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public record AppliedCardDiscountResult(
            UUID bankCardId,
            String cardName,
            CardType cardType,
            String cardImageUrl,
            BigDecimal discountAmount
    ) {}
}
