package com.api.manojmobiles.service;

import com.api.manojmobiles.dto.bankcard.*;
import com.api.manojmobiles.entity.BankCard;
import com.api.manojmobiles.entity.Product;
import com.api.manojmobiles.entity.ProductCardDiscount;
import com.api.manojmobiles.entity.ProductVariant;
import com.api.manojmobiles.entity.enums.CardType;
import com.api.manojmobiles.entity.enums.DiscountType;
import com.api.manojmobiles.exception.BadRequestException;
import com.api.manojmobiles.repository.BankCardRepository;
import com.api.manojmobiles.repository.ProductCardDiscountRepository;
import com.api.manojmobiles.repository.ProductRepository;
import com.api.manojmobiles.repository.ProductVariantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BankCardServiceTest {

    @Mock
    private BankCardRepository bankCardRepository;

    @Mock
    private ProductCardDiscountRepository productCardDiscountRepository;

    @Mock
    private ProductRepository productRepository;

    @Mock
    private ProductVariantRepository productVariantRepository;

    @InjectMocks
    private BankCardService bankCardService;

    private UUID hdfcCardId;
    private UUID product1Id;
    private UUID product2Id;
    private BankCard hdfcCard;
    private Product product1;
    private Product product2;

    @BeforeEach
    void setUp() {
        hdfcCardId = UUID.randomUUID();
        product1Id = UUID.randomUUID();
        product2Id = UUID.randomUUID();

        hdfcCard = BankCard.builder()
                .id(hdfcCardId)
                .name("HDFC Bank Credit Card")
                .bankCode("HDFC")
                .cardType(CardType.CREDIT)
                .allowedBinPrefixes("411111, 524123")
                .displayOrder(1)
                .isActive(true)
                .build();

        product1 = Product.builder().id(product1Id).name("iPhone 16").build();
        product2 = Product.builder().id(product2Id).name("AirPods Pro").build();
    }

    @Test
    void calculateCartOffers_sumsPerProductDiscountsAndRespectsCapAndMinOrder() {
        ProductCardDiscount p1Rule = ProductCardDiscount.builder()
                .id(UUID.randomUUID())
                .product(product1)
                .bankCard(hdfcCard)
                .discountType(DiscountType.PERCENT)
                .discountValue(new BigDecimal("10"))
                .maxDiscountAmount(new BigDecimal("4000.00"))
                .minOrderAmount(new BigDecimal("30000.00"))
                .isActive(true)
                .build();

        ProductCardDiscount p2Rule = ProductCardDiscount.builder()
                .id(UUID.randomUUID())
                .product(product2)
                .bankCard(hdfcCard)
                .discountType(DiscountType.FLAT)
                .discountValue(new BigDecimal("1500.00"))
                .minOrderAmount(new BigDecimal("10000.00"))
                .isActive(true)
                .build();

        when(productCardDiscountRepository.findByProductIdInAndIsActiveTrueAndBankCardIsActiveTrue(any()))
                .thenReturn(List.of(p1Rule, p2Rule));

        CartOffersRequestDTO req = CartOffersRequestDTO.builder()
                .items(List.of(
                        CartOfferItemRequestDTO.builder()
                                .productId(product1Id)
                                .qty(1)
                                .lineTotal(new BigDecimal("79900.00"))
                                .build(),
                        CartOfferItemRequestDTO.builder()
                                .productId(product2Id)
                                .qty(1)
                                .lineTotal(new BigDecimal("24900.00"))
                                .build()
                ))
                .build();

        List<CartOfferResponseDTO> offers = bankCardService.calculateCartOffers(req);

        assertEquals(1, offers.size());
        CartOfferResponseDTO offer = offers.get(0);
        assertEquals(hdfcCardId, offer.getBankCardId());
        assertTrue(offer.isRequiresBinCheck());
        assertEquals(new BigDecimal("5500.00"), offer.getDiscountAmount());
        assertEquals(new BigDecimal("99300.00"), offer.getFinalAmount());
    }

    @Test
    void applyBankCardDiscount_rejectsInvalidBin() {
        when(bankCardRepository.findById(hdfcCardId)).thenReturn(Optional.of(hdfcCard));

        BadRequestException ex = assertThrows(BadRequestException.class, () ->
                bankCardService.applyBankCardDiscount(
                        hdfcCardId,
                        "999999",
                        Map.of(product1Id, new BigDecimal("50000.00")),
                        new BigDecimal("50000.00")
                ));
        assertTrue(ex.getMessage().contains("BIN"));
    }

    @Test
    void applyBankCardDiscount_acceptsMatchingBinAndComputesDiscount() {
        ProductCardDiscount p1Rule = ProductCardDiscount.builder()
                .id(UUID.randomUUID())
                .product(product1)
                .bankCard(hdfcCard)
                .discountType(DiscountType.FLAT)
                .discountValue(new BigDecimal("3000.00"))
                .minOrderAmount(new BigDecimal("20000.00"))
                .isActive(true)
                .build();

        when(bankCardRepository.findById(hdfcCardId)).thenReturn(Optional.of(hdfcCard));
        when(productCardDiscountRepository.findByBankCardIdAndProductIdInAndIsActiveTrue(eq(hdfcCardId), any()))
                .thenReturn(List.of(p1Rule));

        BankCardService.AppliedCardDiscountResult result = bankCardService.applyBankCardDiscount(
                hdfcCardId,
                "411111",
                Map.of(product1Id, new BigDecimal("50000.00")),
                new BigDecimal("50000.00")
        );

        assertEquals(hdfcCardId, result.bankCardId());
        assertEquals("HDFC Bank Credit Card", result.cardName());
        assertEquals(new BigDecimal("3000.00"), result.discountAmount());
    }

    @Test
    void replaceProductCardDiscounts_rejectsDuplicateBankCards() {
        when(bankCardRepository.findById(hdfcCardId)).thenReturn(Optional.of(hdfcCard));
        ProductCardDiscountRequestDTO dup = ProductCardDiscountRequestDTO.builder()
                .bankCardId(hdfcCardId)
                .discountType(DiscountType.FLAT)
                .discountValue(new BigDecimal("1000"))
                .build();

        assertThrows(BadRequestException.class, () ->
                bankCardService.replaceProductCardDiscounts(product1, List.of(dup, dup)));
        verify(productCardDiscountRepository).deleteByProductId(product1Id);
    }

    @Test
    void calculateCartOffers_resolvesProductIdFromVariantIdWhenProductIdOmitted() {
        UUID variantId = UUID.randomUUID();
        ProductVariant variant = ProductVariant.builder()
                .id(variantId)
                .product(product1)
                .sellingPrice(new BigDecimal("40000.00"))
                .build();

        ProductCardDiscount p1Rule = ProductCardDiscount.builder()
                .id(UUID.randomUUID())
                .product(product1)
                .bankCard(hdfcCard)
                .discountType(DiscountType.FLAT)
                .discountValue(new BigDecimal("2500.00"))
                .minOrderAmount(new BigDecimal("20000.00"))
                .isActive(true)
                .build();

        when(productVariantRepository.findAllById(any())).thenReturn(List.of(variant));
        when(productCardDiscountRepository.findByProductIdInAndIsActiveTrueAndBankCardIsActiveTrue(any()))
                .thenReturn(List.of(p1Rule));

        CartOffersRequestDTO req = CartOffersRequestDTO.builder()
                .items(List.of(
                        CartOfferItemRequestDTO.builder()
                                .variantId(variantId)
                                .qty(1)
                                .lineTotal(new BigDecimal("40000.00"))
                                .build()
                ))
                .build();

        List<CartOfferResponseDTO> offers = bankCardService.calculateCartOffers(req);

        assertEquals(1, offers.size());
        assertEquals(new BigDecimal("2500.00"), offers.get(0).getDiscountAmount());
        assertEquals(new BigDecimal("37500.00"), offers.get(0).getFinalAmount());
    }

    @Test
    void calculateCartOffers_discountsOnlyDevicePriceAndIgnoresProtectionPlanAmount() {
        UUID variantId = UUID.randomUUID();
        ProductVariant variant = ProductVariant.builder()
                .id(variantId)
                .product(product1)
                .sellingPrice(new BigDecimal("50000.00"))
                .build();

        ProductCardDiscount percentRule = ProductCardDiscount.builder()
                .id(UUID.randomUUID())
                .product(product1)
                .bankCard(hdfcCard)
                .discountType(DiscountType.PERCENT)
                .discountValue(new BigDecimal("10"))
                .isActive(true)
                .build();

        when(productVariantRepository.findAllById(any())).thenReturn(List.of(variant));
        when(productCardDiscountRepository.findByProductIdInAndIsActiveTrueAndBankCardIsActiveTrue(any()))
                .thenReturn(List.of(percentRule));

        // Even if caller submits lineTotal = 55000 (device 50000 + protection 5000),
        // discount must strictly apply only on variant.sellingPrice * qty (50000 * 10% = 5000).
        CartOffersRequestDTO req = CartOffersRequestDTO.builder()
                .items(List.of(
                        CartOfferItemRequestDTO.builder()
                                .variantId(variantId)
                                .qty(1)
                                .lineTotal(new BigDecimal("55000.00"))
                                .build()
                ))
                .build();

        List<CartOfferResponseDTO> offers = bankCardService.calculateCartOffers(req);

        assertEquals(1, offers.size());
        assertEquals(new BigDecimal("50000.00"), offers.get(0).getCartSubtotal());
        assertEquals(new BigDecimal("5000.00"), offers.get(0).getDiscountAmount());
        assertEquals(new BigDecimal("45000.00"), offers.get(0).getFinalAmount());
    }
}
