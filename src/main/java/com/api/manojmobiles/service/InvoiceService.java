package com.api.manojmobiles.service;

import com.api.manojmobiles.dto.address.AddressResponseDTO;
import com.api.manojmobiles.dto.invoice.InvoiceResponseDTO;
import com.api.manojmobiles.dto.invoice.InvoiceSettingRequestDTO;
import com.api.manojmobiles.dto.invoice.InvoiceSettingResponseDTO;
import com.api.manojmobiles.entity.*;
import com.api.manojmobiles.entity.enums.OrderStatus;
import com.api.manojmobiles.entity.enums.PaymentStatus;
import com.api.manojmobiles.exception.BadRequestException;
import com.api.manojmobiles.exception.ResourceNotFoundException;
import com.api.manojmobiles.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class InvoiceService {

    public static final Long SINGLETON_SETTINGS_ID = 1L;
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal TWO = new BigDecimal("2");
    private static final Set<OrderStatus> PAID_OR_CONFIRMED_STATUSES = EnumSet.of(
            OrderStatus.CONFIRMED,
            OrderStatus.PACKED,
            OrderStatus.SHIPPED,
            OrderStatus.OUT_FOR_DELIVERY,
            OrderStatus.DELIVERED,
            OrderStatus.RETURNED
    );

    private final InvoiceSettingRepository invoiceSettingRepository;
    private final InvoiceSequenceRepository invoiceSequenceRepository;
    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final UserRepository userRepository;

    // ==================== INVOICE SETTINGS ====================

    @Transactional(readOnly = true)
    public InvoiceSettingResponseDTO getInvoiceSettings() {
        return toSettingResponseDTO(loadOrDefaultSettings());
    }

    @Transactional
    public InvoiceSettingResponseDTO updateInvoiceSettings(InvoiceSettingRequestDTO request) {
        InvoiceSetting setting = invoiceSettingRepository.findById(SINGLETON_SETTINGS_ID)
                .orElseGet(() -> InvoiceSetting.builder().id(SINGLETON_SETTINGS_ID).build());

        setting.setLegalBusinessName(request.getLegalBusinessName().trim());
        setting.setGstin(trimToNull(request.getGstin()));
        setting.setInvoicePrefix(request.getInvoicePrefix().trim().toUpperCase(Locale.ROOT));
        setting.setSellerState(trimToNull(request.getSellerState()));
        setting.setStoreAddress(trimToNull(request.getStoreAddress()));
        setting.setSupportPhone(trimToNull(request.getSupportPhone()));
        setting.setSupportEmail(trimToNull(request.getSupportEmail()));
        setting.setPricesIncludeTax(request.getPricesIncludeTax() == null || request.getPricesIncludeTax());
        setting.setTermsAndConditions(trimToNull(request.getTermsAndConditions()));
        setting.setUpdatedAt(LocalDateTime.now());

        return toSettingResponseDTO(invoiceSettingRepository.save(setting));
    }

    // ==================== INVOICE GENERATION & FETCH ====================

    /**
     * Assigns a sequential GST invoice number & invoiceDate idempotently if not already assigned.
     * Safe to invoke repeatedly from payment webhook + verify-payment + user/admin invoice endpoints.
     */
    @Transactional
    public Order assignInvoiceIfMissing(Order order) {
        if (order == null) {
            return null;
        }
        Order target = order.getId() != null
                ? orderRepository.findForUpdateById(order.getId()).orElse(order)
                : order;

        if (target.getInvoiceNumber() != null && !target.getInvoiceNumber().isBlank()) {
            if (target.getInvoiceDate() == null) {
                target.setInvoiceDate(target.getPlacedAt() != null ? target.getPlacedAt() : LocalDateTime.now());
                target = orderRepository.save(target);
            }
            return target;
        }

        LocalDateTime now = LocalDateTime.now();
        InvoiceSetting settings = loadOrDefaultSettings();
        String prefix = settings.getInvoicePrefix() != null && !settings.getInvoicePrefix().isBlank()
                ? settings.getInvoicePrefix().trim().toUpperCase(Locale.ROOT)
                : "INV";

        String invoiceNumber = allocateNextInvoiceNumber(prefix, now.toLocalDate());
        target.setInvoiceNumber(invoiceNumber);
        target.setInvoiceDate(now);
        Order saved = orderRepository.save(target);
        log.info("Assigned sequential invoice {} to order {}", invoiceNumber, saved.getOrderNumber());
        return saved;
    }

    @Transactional
    public InvoiceResponseDTO generateInvoiceForAdmin(UUID orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id: " + orderId));
        Order updated = assignInvoiceIfMissing(order);
        return buildInvoiceDTO(updated);
    }

    @Transactional(readOnly = true)
    public InvoiceResponseDTO getInvoiceForAdmin(UUID orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id: " + orderId));
        return buildInvoiceDTO(order);
    }

    @Transactional
    public InvoiceResponseDTO getInvoiceForCustomer(String username, UUID orderId) {
        User user = userRepository.findByEmail(username)
                .orElseGet(() -> userRepository.findByPhone(username)
                        .orElseThrow(() -> new ResourceNotFoundException("User not found")));

        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found with id: " + orderId));

        if (order.getUser() == null || !order.getUser().getId().equals(user.getId())) {
            throw new BadRequestException("You do not have permission to access this invoice");
        }

        Payment payment = paymentRepository.findByOrderId(order.getId()).orElse(null);
        boolean isPaid = (payment != null && payment.getStatus() == PaymentStatus.SUCCESS)
                || (order.getOrderStatus() != null && PAID_OR_CONFIRMED_STATUSES.contains(order.getOrderStatus()));
        if (!isPaid) {
            throw new BadRequestException("Invoice is available only after payment is confirmed");
        }

        Order updated = assignInvoiceIfMissing(order);
        return buildInvoiceDTO(updated, payment);
    }

    // ==================== SEQUENCE & GST CALCULATION HELPERS ====================

    /**
     * Computes Indian Financial Year code (Apr 1 – Mar 31), e.g., 2026-12-01 -> "2627", 2027-02-15 -> "2627".
     */
    public String computeIndianFinancialYear(LocalDate date) {
        LocalDate effectiveDate = date != null ? date : LocalDate.now();
        int year = effectiveDate.getYear();
        int startYear = effectiveDate.getMonthValue() >= 4 ? year : year - 1;
        int endYear = startYear + 1;
        return String.format("%02d%02d", Math.floorMod(startYear, 100), Math.floorMod(endYear, 100));
    }

    private String allocateNextInvoiceNumber(String prefix, LocalDate date) {
        String fy = computeIndianFinancialYear(date);
        InvoiceSequence seq = invoiceSequenceRepository.findForUpdateByFinancialYear(fy)
                .orElseGet(() -> invoiceSequenceRepository.saveAndFlush(
                        InvoiceSequence.builder()
                                .financialYear(fy)
                                .lastSequence(0L)
                                .build()));

        long nextVal = (seq.getLastSequence() != null ? seq.getLastSequence() : 0L) + 1L;
        seq.setLastSequence(nextVal);
        invoiceSequenceRepository.save(seq);
        return String.format("%s-%s-%04d", prefix, fy, nextVal);
    }

    private InvoiceResponseDTO buildInvoiceDTO(Order order) {
        Payment payment = paymentRepository.findByOrderId(order.getId()).orElse(null);
        return buildInvoiceDTO(order, payment);
    }

    private InvoiceResponseDTO buildInvoiceDTO(Order order, Payment payment) {
        InvoiceSetting settings = loadOrDefaultSettings();
        User customer = order.getUser();
        Address address = order.getAddress();

        String placeOfSupply = address != null ? trimToNull(address.getState()) : null;
        String sellerState = trimToNull(settings.getSellerState());
        boolean interState = sellerState != null
                && placeOfSupply != null
                && !sellerState.equalsIgnoreCase(placeOfSupply);

        List<InvoiceResponseDTO.InvoiceItemDTO> invoiceItems = new ArrayList<>();
        BigDecimal deviceSubtotal = BigDecimal.ZERO;
        BigDecimal protectionPlansSubtotal = BigDecimal.ZERO;
        BigDecimal taxableSubtotal = BigDecimal.ZERO;
        BigDecimal totalCgst = BigDecimal.ZERO;
        BigDecimal totalSgst = BigDecimal.ZERO;
        BigDecimal totalIgst = BigDecimal.ZERO;
        BigDecimal totalTaxAmount = BigDecimal.ZERO;

        List<OrderItem> orderItems = order.getOrderItems() != null ? order.getOrderItems() : List.of();
        for (OrderItem item : orderItems) {
            ProductVariant variant = item.getVariant();
            Product product = variant != null ? variant.getProduct() : null;

            BigDecimal unitPrice = item.getPrice() != null ? item.getPrice() : BigDecimal.ZERO;
            BigDecimal lineTotal = item.getSubtotal() != null
                    ? item.getSubtotal()
                    : unitPrice.multiply(BigDecimal.valueOf(item.getQty()));
            BigDecimal gstPercent = variant != null && variant.getGstPercent() != null
                    ? new BigDecimal(variant.getGstPercent().toString())
                    : BigDecimal.ZERO;

            BigDecimal taxableValue;
            BigDecimal taxAmount;
            if (gstPercent.compareTo(BigDecimal.ZERO) <= 0) {
                taxableValue = lineTotal.setScale(2, RoundingMode.HALF_UP);
                taxAmount = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
            } else if (settings.isPricesIncludeTax()) {
                BigDecimal divisor = HUNDRED.add(gstPercent);
                taxableValue = lineTotal.multiply(HUNDRED).divide(divisor, 2, RoundingMode.HALF_UP);
                taxAmount = lineTotal.subtract(taxableValue).setScale(2, RoundingMode.HALF_UP);
            } else {
                taxableValue = lineTotal.setScale(2, RoundingMode.HALF_UP);
                taxAmount = taxableValue.multiply(gstPercent).divide(HUNDRED, 2, RoundingMode.HALF_UP);
            }

            BigDecimal cgst = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
            BigDecimal sgst = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
            BigDecimal igst = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
            if (interState) {
                igst = taxAmount;
            } else {
                cgst = taxAmount.divide(TWO, 2, RoundingMode.HALF_UP);
                sgst = taxAmount.subtract(cgst).setScale(2, RoundingMode.HALF_UP);
            }

            BigDecimal protectionPlanUnitPrice = item.getProtectionPlanPrice();
            BigDecimal protectionPlanTotal = protectionPlanUnitPrice != null
                    ? protectionPlanUnitPrice.multiply(BigDecimal.valueOf(item.getQty())).setScale(2, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

            deviceSubtotal = deviceSubtotal.add(lineTotal);
            protectionPlansSubtotal = protectionPlansSubtotal.add(protectionPlanTotal);
            taxableSubtotal = taxableSubtotal.add(taxableValue);
            totalCgst = totalCgst.add(cgst);
            totalSgst = totalSgst.add(sgst);
            totalIgst = totalIgst.add(igst);
            totalTaxAmount = totalTaxAmount.add(taxAmount);

            invoiceItems.add(InvoiceResponseDTO.InvoiceItemDTO.builder()
                    .productId(product != null ? product.getId() : null)
                    .variantId(variant != null ? variant.getId() : null)
                    .productName(product != null ? product.getName() : null)
                    .variantName(variant != null ? variant.getVariantName() : null)
                    .sku(variant != null ? variant.getSku() : null)
                    .qty(item.getQty())
                    .mrp(variant != null ? variant.getMrp() : null)
                    .unitPrice(unitPrice.setScale(2, RoundingMode.HALF_UP))
                    .lineTotal(lineTotal.setScale(2, RoundingMode.HALF_UP))
                    .gstPercent(gstPercent.setScale(2, RoundingMode.HALF_UP))
                    .taxableValue(taxableValue)
                    .cgstAmount(cgst)
                    .sgstAmount(sgst)
                    .igstAmount(igst)
                    .taxAmount(taxAmount)
                    .protectionPlanId(item.getProtectionPlanId())
                    .protectionPlanName(item.getProtectionPlanName())
                    .protectionPlanProvider(item.getProtectionPlanProvider())
                    .protectionPlanTenure(item.getProtectionPlanTenure())
                    .protectionPlanPrice(protectionPlanUnitPrice != null
                            ? protectionPlanUnitPrice.setScale(2, RoundingMode.HALF_UP)
                            : null)
                    .protectionPlanTotal(protectionPlanUnitPrice != null ? protectionPlanTotal : null)
                    .protectionPolicyNumber(item.getProtectionPolicyNumber())
                    .protectionActivationStatus(item.getProtectionActivationStatus())
                    .build());
        }

        BigDecimal itemsSubtotal = deviceSubtotal.add(protectionPlansSubtotal);

        AddressResponseDTO addressDTO = address != null
                ? AddressResponseDTO.builder()
                        .id(address.getId())
                        .label(address.getLabel())
                        .recipientName((address.getRecipientName() != null && !address.getRecipientName().isBlank())
                                ? address.getRecipientName()
                                : (customer != null ? customer.getName() : null))
                        .phone((address.getPhone() != null && !address.getPhone().isBlank())
                                ? address.getPhone()
                                : (customer != null ? customer.getPhone() : null))
                        .addressLine(address.getAddressLine())
                        .landmark(address.getLandmark())
                        .city(address.getCity())
                        .state(address.getState())
                        .pincode(address.getPincode())
                        .lat(address.getLat() != null ? address.getLat() : address.getLatitude())
                        .lng(address.getLng() != null ? address.getLng() : address.getLongitude())
                        .isDefault(address.getIsDefault())
                        .build()
                : null;

        BigDecimal amountPaid = payment != null && payment.getStatus() == PaymentStatus.SUCCESS
                ? order.getTotalAmount()
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

        return InvoiceResponseDTO.builder()
                .orderId(order.getId())
                .orderNumber(order.getOrderNumber())
                .invoiceNumber(order.getInvoiceNumber())
                .invoiceDate(order.getInvoiceDate())
                .placedAt(order.getPlacedAt())
                .orderStatus(order.getOrderStatus())
                .seller(InvoiceResponseDTO.SellerInfoDTO.builder()
                        .legalBusinessName(settings.getLegalBusinessName())
                        .gstin(settings.getGstin())
                        .sellerState(settings.getSellerState())
                        .storeAddress(settings.getStoreAddress())
                        .supportPhone(settings.getSupportPhone())
                        .supportEmail(settings.getSupportEmail())
                        .pricesIncludeTax(settings.isPricesIncludeTax())
                        .termsAndConditions(settings.getTermsAndConditions())
                        .build())
                .customerName(customer != null ? customer.getName() : null)
                .customerEmail(customer != null ? customer.getEmail() : null)
                .customerPhone(customer != null ? customer.getPhone() : null)
                .shippingAddress(addressDTO)
                .placeOfSupply(placeOfSupply)
                .interState(interState)
                .items(invoiceItems)
                .deviceSubtotal(deviceSubtotal.setScale(2, RoundingMode.HALF_UP))
                .protectionPlansSubtotal(protectionPlansSubtotal.setScale(2, RoundingMode.HALF_UP))
                .itemsSubtotal(itemsSubtotal.setScale(2, RoundingMode.HALF_UP))
                .taxableSubtotal(taxableSubtotal.setScale(2, RoundingMode.HALF_UP))
                .totalCgst(totalCgst.setScale(2, RoundingMode.HALF_UP))
                .totalSgst(totalSgst.setScale(2, RoundingMode.HALF_UP))
                .totalIgst(totalIgst.setScale(2, RoundingMode.HALF_UP))
                .totalTaxAmount(totalTaxAmount.setScale(2, RoundingMode.HALF_UP))
                .gstAmount(order.getGstAmount() != null ? order.getGstAmount() : totalTaxAmount.setScale(2, RoundingMode.HALF_UP))
                .discountAmount(order.getDiscountAmount())
                .appliedBankCardId(order.getAppliedBankCardId())
                .appliedCardName(order.getAppliedCardName())
                .deliveryCharge(order.getDeliveryCharge())
                .totalAmount(order.getTotalAmount())
                .amountPaid(amountPaid)
                .paymentMethod(payment != null ? payment.getMethod() : null)
                .paymentStatus(payment != null ? payment.getStatus() : null)
                .txnId(payment != null ? payment.getTxnId() : null)
                .pgTransactionId(payment != null ? payment.getPgTransactionId() : null)
                .paymentMode(payment != null ? payment.getPaymentMode() : null)
                .paidAt(payment != null ? payment.getPaidAt() : null)
                .build();
    }

    private InvoiceSetting loadOrDefaultSettings() {
        return invoiceSettingRepository.findById(SINGLETON_SETTINGS_ID)
                .orElseGet(() -> InvoiceSetting.builder()
                        .id(SINGLETON_SETTINGS_ID)
                        .legalBusinessName("Manoj Mobiles")
                        .invoicePrefix("INV")
                        .sellerState("Delhi")
                        .pricesIncludeTax(true)
                        .termsAndConditions("Goods once sold are covered under manufacturer warranty terms.")
                        .build());
    }

    private InvoiceSettingResponseDTO toSettingResponseDTO(InvoiceSetting setting) {
        return InvoiceSettingResponseDTO.builder()
                .legalBusinessName(setting.getLegalBusinessName())
                .gstin(setting.getGstin())
                .invoicePrefix(setting.getInvoicePrefix())
                .sellerState(setting.getSellerState())
                .storeAddress(setting.getStoreAddress())
                .supportPhone(setting.getSupportPhone())
                .supportEmail(setting.getSupportEmail())
                .pricesIncludeTax(setting.isPricesIncludeTax())
                .termsAndConditions(setting.getTermsAndConditions())
                .updatedAt(setting.getUpdatedAt())
                .build();
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
