package com.api.manojmobiles.service;

import com.api.manojmobiles.config.PineLabsConfig;
import com.api.manojmobiles.config.ShiprocketProperties;
import com.api.manojmobiles.dto.delivery.TrackingEventDTO;
import com.api.manojmobiles.dto.delivery.TrackingEventType;
import com.api.manojmobiles.entity.*;
import com.api.manojmobiles.entity.enums.*;
import com.api.manojmobiles.exception.BadRequestException;
import com.api.manojmobiles.exception.ResourceNotFoundException;
import com.api.manojmobiles.repository.*;
import com.api.manojmobiles.service.shiprocket.ShiprocketService;
import com.api.manojmobiles.service.sms.SmsService;
import com.api.manojmobiles.service.sms.SmsTemplate;
import com.api.manojmobiles.service.whatsapp.WhatsAppService;
import com.api.manojmobiles.service.whatsapp.WhatsAppTemplate;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.*;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;

@Slf4j
@Service
public class PineLabsPaymentService {

    private final PineLabsConfig pineLabsConfig;
    private final RestTemplate pineLabsRestTemplate;
    private final PaymentRepository paymentRepository;
    private final OrderRepository orderRepository;
    private final OrderStatusHistoryRepository statusHistoryRepository;
    private final ProductVariantRepository productVariantRepository;
    private final InventoryLogRepository inventoryLogRepository;
    private final NotificationService notificationService;
    private final SmsService smsService;
    private final WhatsAppService whatsAppService;
    private final SimpMessagingTemplate messagingTemplate;
    private final ShiprocketService shiprocketService;
    private final ShiprocketProperties shiprocketProperties;
    private final InvoiceService invoiceService;

    @Autowired
    public PineLabsPaymentService(
            PineLabsConfig pineLabsConfig,
            RestTemplate pineLabsRestTemplate,
            PaymentRepository paymentRepository,
            OrderRepository orderRepository,
            OrderStatusHistoryRepository statusHistoryRepository,
            ProductVariantRepository productVariantRepository,
            InventoryLogRepository inventoryLogRepository,
            NotificationService notificationService,
            SmsService smsService,
            WhatsAppService whatsAppService,
            SimpMessagingTemplate messagingTemplate,
            ShiprocketService shiprocketService,
            ShiprocketProperties shiprocketProperties,
            InvoiceService invoiceService) {
        this.pineLabsConfig = pineLabsConfig;
        this.pineLabsRestTemplate = pineLabsRestTemplate;
        this.paymentRepository = paymentRepository;
        this.orderRepository = orderRepository;
        this.statusHistoryRepository = statusHistoryRepository;
        this.productVariantRepository = productVariantRepository;
        this.inventoryLogRepository = inventoryLogRepository;
        this.notificationService = notificationService;
        this.smsService = smsService;
        this.whatsAppService = whatsAppService;
        this.messagingTemplate = messagingTemplate;
        this.shiprocketService = shiprocketService;
        this.shiprocketProperties = shiprocketProperties;
        this.invoiceService = invoiceService;
    }

    PineLabsPaymentService(
            PineLabsConfig pineLabsConfig,
            RestTemplate pineLabsRestTemplate,
            PaymentRepository paymentRepository,
            OrderRepository orderRepository) {
        this(pineLabsConfig, pineLabsRestTemplate, paymentRepository, orderRepository,
                null, null, null, null, null, null, null, null, null, null);
    }

    /**
     * Creates a Pine Labs Plural v2 checkout order and returns the hosted redirect URL.
     * Amount is sent in paisa (INR smallest unit).
     * Generates a fresh unique merchant_order_reference on retries so Pine Labs never rejects with 422 DUPLICATE_REQUEST.
     */
    public String createPaymentOrder(Order order, Payment payment, String returnUrl) {
        if (payment.getStatus() == PaymentStatus.SUCCESS
                || payment.getStatus() == PaymentStatus.REFUND_PENDING
                || payment.getStatus() == PaymentStatus.REFUNDED) {
            throw new BadRequestException("Payment is already completed for this order");
        }

        try {
            int prevAttempts = payment.getAttemptCount() != null ? payment.getAttemptCount() : 0;
            if (prevAttempts == 0 && ((payment.getPgTransactionId() != null && !payment.getPgTransactionId().isBlank())
                    || (payment.getMerchantOrderReference() != null && !payment.getMerchantOrderReference().isBlank()))) {
                prevAttempts = 1;
            }
            int attempt = prevAttempts + 1;
            String merchantRef = buildUniqueMerchantReference(order.getOrderNumber(), attempt);

            long amountInPaisa = order.getTotalAmount()
                    .multiply(BigDecimal.valueOf(100))
                    .setScale(0, RoundingMode.HALF_UP)
                    .longValue();

            Map<String, Object> orderAmount = new HashMap<>();
            orderAmount.put("value", amountInPaisa);
            orderAmount.put("currency", "INR");

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("merchant_order_reference", merchantRef);
            body.put("order_amount", orderAmount);
            body.put("integration_mode", "REDIRECT");
            if (order.getAppliedBankCardId() != null) {
                body.put("allowed_payment_methods", List.of("CARD"));
            }

            String effectiveCallback = resolveCallbackUrl(order, returnUrl);
            if (effectiveCallback != null) {
                body.put("callback_url", effectiveCallback);
            }

            User user = order.getUser();
            if (user != null) {
                Map<String, Object> customer = buildCustomerPayload(user);
                body.put("purchase_details", Map.of("customer", customer));
            }

            ResponseEntity<Map<String, Object>> response = exchangeWithAuth(
                    pineLabsConfig.getBaseUrl() + "/api/checkout/v1/orders",
                    HttpMethod.POST,
                    body
            );

            Map<String, Object> responseBody = response.getBody();
            if (responseBody == null) {
                throw new BadRequestException("Empty response from Pine Labs");
            }

            Map<String, Object> data = unwrapData(responseBody);
            String plOrderId = extractString(data, responseBody, "order_id");
            String redirectUrl = extractString(data, responseBody, "redirect_url");

            payment.setAttemptCount(attempt);
            payment.setMerchantOrderReference(merchantRef);
            payment.setTxnId(merchantRef);
            payment.setStatus(PaymentStatus.PENDING);
            if (plOrderId != null) {
                payment.setPgTransactionId(plOrderId);
            }
            paymentRepository.save(payment);

            log.info("Pine Labs order created: {} for order {} (attempt={}, merchantRef={}), redirectUrl: {}",
                    plOrderId, order.getOrderNumber(), attempt, merchantRef, redirectUrl);

            return redirectUrl;

        } catch (BadRequestException e) {
            throw e;
        } catch (Exception e) {
            log.error("Failed to create Pine Labs payment for order {}: {}",
                    order.getOrderNumber(), e.getMessage(), e);
            throw new BadRequestException("Payment gateway error: " + e.getMessage());
        }
    }

    private String buildUniqueMerchantReference(String orderNumber, int attempt) {
        String base = (orderNumber != null && !orderNumber.isBlank()) ? orderNumber.trim() : "ORD";
        if (attempt <= 1) {
            return base.length() > 50 ? base.substring(0, 50) : base;
        }
        String suffix = "-R" + attempt + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 6).toUpperCase(Locale.ROOT);
        int maxBaseLen = Math.max(1, 50 - suffix.length());
        String trimmedBase = base.length() > maxBaseLen ? base.substring(0, maxBaseLen) : base;
        return trimmedBase + suffix;
    }

    /**
     * Fetches the current payment or refund status from Pine Labs and updates our database idempotently.
     * Called by the webhook controller or verify-payment endpoint.
     */
    @Transactional
    public void syncPaymentStatus(String pgOrderId) {
        if (pgOrderId == null || pgOrderId.isBlank()) {
            return;
        }
        String trimmedId = pgOrderId.trim();
        Optional<Payment> byCharge = paymentRepository.findByPgTransactionId(trimmedId);
        if (byCharge.isPresent()) {
            Payment payment = byCharge.get();
            if (payment.getStatus() == PaymentStatus.REFUND_PENDING) {
                syncRefundEntity(payment);
            } else {
                syncPaymentEntity(payment, trimmedId);
            }
            return;
        }

        Payment refundPayment = paymentRepository.findByRefundId(trimmedId)
                .orElseThrow(() -> new BadRequestException("Payment not found for PG order: " + pgOrderId));
        syncRefundEntity(refundPayment);
    }

    @Transactional
    public void syncRefundByParentOrderId(String parentOrderId) {
        if (parentOrderId == null || parentOrderId.isBlank()) {
            return;
        }
        paymentRepository.findByPgTransactionId(parentOrderId.trim())
                .ifPresent(this::syncRefundEntity);
    }

    @Transactional
    public void syncPaymentStatusByOrderNumber(String orderNumber) {
        if (orderNumber == null || orderNumber.isBlank()) {
            return;
        }
        String trimmedRef = orderNumber.trim();
        Optional<Payment> byMerchantRef = paymentRepository.findByMerchantOrderReference(trimmedRef);
        if (byMerchantRef.isPresent()) {
            Payment payment = byMerchantRef.get();
            if (payment.getStatus() == PaymentStatus.REFUND_PENDING) {
                syncRefundEntity(payment);
                return;
            }
            if (payment.getPgTransactionId() == null || payment.getPgTransactionId().isBlank()) {
                log.warn("Cannot sync Pine Labs status for {} — pgTransactionId is null", trimmedRef);
                return;
            }
            syncPaymentEntity(payment, payment.getPgTransactionId());
            return;
        }

        Order order = orderRepository.findByOrderNumber(trimmedRef)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found for reference: " + orderNumber));
        Payment payment = paymentRepository.findByOrderId(order.getId())
                .orElseThrow(() -> new BadRequestException("Payment not found for order: " + orderNumber));
        if (payment.getStatus() == PaymentStatus.REFUND_PENDING) {
            syncRefundEntity(payment);
            return;
        }
        if (payment.getPgTransactionId() == null || payment.getPgTransactionId().isBlank()) {
            log.warn("Cannot sync Pine Labs status for {} — pgTransactionId is null", orderNumber);
            return;
        }
        syncPaymentEntity(payment, payment.getPgTransactionId());
    }

    @Transactional
    public void syncPaymentStatusForOrder(Order order, Payment payment) {
        if (payment == null) {
            throw new BadRequestException("No payment record found for this order");
        }
        if (payment.getStatus() == PaymentStatus.REFUND_PENDING || payment.getStatus() == PaymentStatus.REFUNDED) {
            syncRefundEntity(payment);
            return;
        }
        if (payment.getPgTransactionId() == null || payment.getPgTransactionId().isBlank()) {
            throw new BadRequestException("No Pine Labs transaction initiated for this order");
        }
        syncPaymentEntity(payment, payment.getPgTransactionId());
    }

    private void syncPaymentEntity(Payment payment, String pgOrderId) {
        if (payment.getStatus() == PaymentStatus.SUCCESS
                || payment.getStatus() == PaymentStatus.REFUND_PENDING
                || payment.getStatus() == PaymentStatus.REFUNDED) {
            log.info("Payment {} for order {} already in terminal/paid state ({}), skipping duplicate sync",
                    pgOrderId, payment.getOrder().getOrderNumber(), payment.getStatus());
            return;
        }

        try {
            ResponseEntity<Map<String, Object>> response = exchangeWithAuth(
                    pineLabsConfig.getBaseUrl() + "/api/pay/v1/orders/" + pgOrderId,
                    HttpMethod.GET,
                    null
            );

            Map<String, Object> responseBody = response.getBody();
            if (responseBody == null) {
                log.warn("Empty response when fetching Pine Labs order status for {}", pgOrderId);
                return;
            }

            Map<String, Object> data = unwrapData(responseBody);
            String status = Optional.ofNullable(extractString(data, responseBody, "status")).orElse("UNKNOWN");
            log.info("Pine Labs status for order {}: {}", pgOrderId, status);

            Order order = payment.getOrder();
            String paymentMode = extractPaymentMode(data);

            if ("CHARGED".equalsIgnoreCase(status) || "CAPTURED".equalsIgnoreCase(status)
                    || "PROCESSED".equalsIgnoreCase(status) || "SUCCESS".equalsIgnoreCase(status)
                    || "COMPLETED".equalsIgnoreCase(status)) {
                markPaymentSuccess(order, payment, pgOrderId, paymentMode);

            } else if (isFailureStatus(status)) {
                markPaymentFailed(order, payment);

            } else {
                log.info("Pine Labs status '{}' - no DB change for order {}", status, order.getOrderNumber());
            }

        } catch (Exception e) {
            log.error("Failed to sync Pine Labs status for {}: {}", pgOrderId, e.getMessage(), e);
        }
    }

    /**
     * Initiates a refund via Pine Labs Plural v2 Refunds API (`POST /api/pay/v1/refunds/{order_id}`).
     * When {@code throwOnError} is false (used inside order cancellation), failures mark REFUND_FAILED so
     * cancellation and inventory restock still persist and admin can retry later.
     */
    public void initiateRefund(
            Order order,
            Payment payment,
            BigDecimal amountOverride,
            String idempotencySuffix,
            String reason,
            boolean throwOnError) {
        if (payment == null) {
            return;
        }
        if (payment.getStatus() == PaymentStatus.REFUNDED || payment.getStatus() == PaymentStatus.REFUND_PENDING) {
            log.info("Refund already {} for order {}, skipping duplicate request", payment.getStatus(), order.getOrderNumber());
            return;
        }
        if (payment.getStatus() != PaymentStatus.SUCCESS && payment.getStatus() != PaymentStatus.REFUND_FAILED) {
            if (throwOnError) {
                throw new BadRequestException("Refund is only applicable for completed payments (current: " + payment.getStatus() + ")");
            }
            return;
        }
        if (payment.getPgTransactionId() == null || payment.getPgTransactionId().isBlank()) {
            String msg = "Pine Labs order ID is missing for order " + order.getOrderNumber();
            payment.setStatus(PaymentStatus.REFUND_FAILED);
            paymentRepository.save(payment);
            if (throwOnError) {
                throw new BadRequestException(msg);
            }
            log.error(msg);
            return;
        }

        BigDecimal targetAmount = amountOverride != null ? amountOverride : payment.getAmount();
        long amountInPaisa = targetAmount.multiply(BigDecimal.valueOf(100))
                .setScale(0, RoundingMode.HALF_UP)
                .longValue();
        if (amountInPaisa < 100) {
            String msg = "Pine Labs does not support refunds less than ₹1.00";
            if (throwOnError) {
                throw new BadRequestException(msg);
            }
            log.warn("Skipping Pine Labs refund for {}: {}", order.getOrderNumber(), msg);
            return;
        }

        String merchantRef;
        if (payment.getStatus() == PaymentStatus.REFUND_FAILED) {
            merchantRef = "REF-" + UUID.randomUUID();
        } else if (idempotencySuffix != null && !idempotencySuffix.isBlank()) {
            String candidate = "REF-" + idempotencySuffix.trim();
            merchantRef = candidate.length() > 50 ? candidate.substring(0, 50) : candidate;
        } else {
            merchantRef = "REF-" + (order.getId() != null ? order.getId() : UUID.randomUUID());
        }

        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("merchant_order_reference", merchantRef);
            body.put("order_amount", Map.of("value", amountInPaisa, "currency", "INR"));
            body.put("destination", "SOURCE");

            Map<String, String> metadata = new LinkedHashMap<>();
            if (order.getOrderNumber() != null) {
                metadata.put("orderNumber", order.getOrderNumber());
            }
            if (reason != null && !reason.isBlank()) {
                String cleanReason = reason.trim();
                metadata.put("reason", cleanReason.length() > 250 ? cleanReason.substring(0, 250) : cleanReason);
            }
            if (!metadata.isEmpty()) {
                body.put("merchant_metadata", metadata);
            }

            ResponseEntity<Map<String, Object>> response = exchangeWithAuth(
                    pineLabsConfig.getBaseUrl() + "/api/pay/v1/refunds/" + payment.getPgTransactionId().trim(),
                    HttpMethod.POST,
                    body
            );

            Map<String, Object> responseBody = response.getBody();
            if (responseBody == null) {
                throw new BadRequestException("Empty response from Pine Labs refund API");
            }

            Map<String, Object> data = unwrapData(responseBody);
            String refundOrderId = extractString(data, responseBody, "order_id");
            String status = Optional.ofNullable(extractString(data, responseBody, "status")).orElse("PENDING");

            if (refundOrderId != null && !refundOrderId.isBlank()) {
                payment.setRefundId(refundOrderId);
            }
            payment.setRefundReference(merchantRef);

            if ("PROCESSED".equalsIgnoreCase(status) || "CHARGED".equalsIgnoreCase(status) || "SUCCESS".equalsIgnoreCase(status)) {
                payment.setStatus(PaymentStatus.REFUNDED);
                payment.setRefundedAt(LocalDateTime.now());
                paymentRepository.save(payment);
                log.info("Pine Labs refund PROCESSED immediately for order {} (refundId={})", order.getOrderNumber(), refundOrderId);
                onRefundProcessed(order, payment, targetAmount);
            } else if ("FAILED".equalsIgnoreCase(status)) {
                payment.setStatus(PaymentStatus.REFUND_FAILED);
                paymentRepository.save(payment);
                if (throwOnError) {
                    throw new BadRequestException("Pine Labs marked refund as FAILED");
                }
            } else {
                payment.setStatus(PaymentStatus.REFUND_PENDING);
                paymentRepository.save(payment);
                log.info("Pine Labs refund initiated ({}) for order {} (refundId={})", status, order.getOrderNumber(), refundOrderId);
            }

        } catch (BadRequestException ex) {
            if (payment.getStatus() != PaymentStatus.REFUND_FAILED) {
                payment.setStatus(PaymentStatus.REFUND_FAILED);
                paymentRepository.save(payment);
            }
            if (throwOnError) {
                throw ex;
            }
            log.error("Pine Labs refund error for order {}: {}", order.getOrderNumber(), ex.getMessage());
        } catch (HttpStatusCodeException ex) {
            String errBody = ex.getResponseBodyAsString();
            payment.setStatus(PaymentStatus.REFUND_FAILED);
            paymentRepository.save(payment);
            String msg = "Pine Labs refund failed (" + ex.getStatusCode().value() + "): " + errBody;
            log.error("Pine Labs refund failed for order {}: {}", order.getOrderNumber(), msg);
            if (throwOnError) {
                throw new BadRequestException(msg);
            }
        } catch (Exception ex) {
            payment.setStatus(PaymentStatus.REFUND_FAILED);
            paymentRepository.save(payment);
            log.error("Unexpected error initiating Pine Labs refund for order {}: {}", order.getOrderNumber(), ex.getMessage(), ex);
            if (throwOnError) {
                throw new BadRequestException("Pine Labs refund error: " + ex.getMessage());
            }
        }
    }

    @Transactional
    public void syncRefundEntity(Payment payment) {
        if (payment == null || payment.getStatus() == PaymentStatus.REFUNDED) {
            return;
        }
        if (payment.getRefundId() == null || payment.getRefundId().isBlank()) {
            log.warn("Cannot sync Pine Labs refund — refundId is null for order {}",
                    payment.getOrder() != null ? payment.getOrder().getOrderNumber() : "unknown");
            return;
        }

        try {
            ResponseEntity<Map<String, Object>> response = exchangeWithAuth(
                    pineLabsConfig.getBaseUrl() + "/api/pay/v1/orders/" + payment.getRefundId().trim(),
                    HttpMethod.GET,
                    null
            );

            Map<String, Object> responseBody = response.getBody();
            if (responseBody == null) {
                return;
            }

            Map<String, Object> data = unwrapData(responseBody);
            String status = Optional.ofNullable(extractString(data, responseBody, "status")).orElse("PENDING");
            Order order = payment.getOrder();
            log.info("Pine Labs refund status for order {} (refundId={}): {}",
                    order != null ? order.getOrderNumber() : "unknown", payment.getRefundId(), status);

            if ("PROCESSED".equalsIgnoreCase(status) || "CHARGED".equalsIgnoreCase(status) || "SUCCESS".equalsIgnoreCase(status)) {
                payment.setStatus(PaymentStatus.REFUNDED);
                payment.setRefundedAt(LocalDateTime.now());
                paymentRepository.save(payment);
                if (order != null) {
                    onRefundProcessed(order, payment, payment.getAmount());
                }
            } else if ("FAILED".equalsIgnoreCase(status) || "CANCELLED".equalsIgnoreCase(status)) {
                payment.setStatus(PaymentStatus.REFUND_FAILED);
                paymentRepository.save(payment);
            }
        } catch (Exception ex) {
            log.error("Failed to sync Pine Labs refund status for refundId {}: {}", payment.getRefundId(), ex.getMessage());
        }
    }

    @Transactional
    public void expirePendingOrderIfUnpaid(UUID orderId) {
        if (orderId == null) {
            return;
        }
        Order order = orderRepository.findById(orderId).orElse(null);
        if (order == null || order.getOrderStatus() != OrderStatus.PLACED) {
            return;
        }
        Payment payment = paymentRepository.findByOrderId(order.getId()).orElse(null);
        if (payment == null || payment.getStatus() != PaymentStatus.PENDING) {
            return;
        }

        if (payment.getPgTransactionId() != null && !payment.getPgTransactionId().isBlank()) {
            try {
                ResponseEntity<Map<String, Object>> response = exchangeWithAuth(
                        pineLabsConfig.getBaseUrl() + "/api/pay/v1/orders/" + payment.getPgTransactionId().trim(),
                        HttpMethod.GET,
                        null
                );
                Map<String, Object> responseBody = response.getBody();
                if (responseBody != null) {
                    Map<String, Object> data = unwrapData(responseBody);
                    String status = Optional.ofNullable(extractString(data, responseBody, "status")).orElse("PENDING");
                    if ("CHARGED".equalsIgnoreCase(status) || "CAPTURED".equalsIgnoreCase(status)
                            || "PROCESSED".equalsIgnoreCase(status) || "SUCCESS".equalsIgnoreCase(status)) {
                        markPaymentSuccess(order, payment, payment.getPgTransactionId(), extractPaymentMode(data));
                        return;
                    }
                }
            } catch (Exception ex) {
                log.warn("Pine Labs check failed while expiring pending order {}: {}", order.getOrderNumber(), ex.getMessage());
            }
        }

        log.info("Expiring stale unpaid order {} (payment still PENDING after timeout)", order.getOrderNumber());
        markPaymentFailed(order, payment);
    }

    @Transactional
    public void syncAllPendingRefunds() {
        List<Payment> pendingRefunds = paymentRepository.findByStatus(PaymentStatus.REFUND_PENDING);
        for (Payment payment : pendingRefunds) {
            syncRefundEntity(payment);
        }
    }

    private void markPaymentSuccess(Order order, Payment payment, String pgOrderId, String paymentMode) {
        payment.setStatus(PaymentStatus.SUCCESS);
        payment.setPaidAt(LocalDateTime.now());
        payment.setTxnId(pgOrderId);
        if (paymentMode != null) {
            payment.setPaymentMode(paymentMode);
        }
        order.setOrderStatus(OrderStatus.CONFIRMED);
        order.setUpdatedAt(LocalDateTime.now());

        paymentRepository.save(payment);
        orderRepository.save(order);

        log.info("Payment SUCCESS for order {}", order.getOrderNumber());
        onPaymentConfirmed(order, payment);
    }

    private void markPaymentFailed(Order order, Payment payment) {
        if (payment.getStatus() != PaymentStatus.FAILED) {
            payment.setStatus(PaymentStatus.FAILED);
            paymentRepository.save(payment);
        }
        if (order.getOrderStatus() == OrderStatus.PAYMENT_FAILED
                || order.getOrderStatus() == OrderStatus.CANCELLED) {
            return;
        }
        order.setOrderStatus(OrderStatus.PAYMENT_FAILED);
        order.setUpdatedAt(LocalDateTime.now());
        orderRepository.save(order);

        log.info("Payment FAILED for order {}", order.getOrderNumber());
        onPaymentFailed(order, payment);
    }

    private boolean isFailureStatus(String status) {
        if (status == null) return false;
        String upper = status.trim().toUpperCase(Locale.ROOT);
        return upper.equals("FAILED") || upper.equals("CANCELLED") || upper.equals("CANCELED")
                || upper.equals("EXPIRED") || upper.equals("DECLINED")
                || upper.equals("ABORTED") || upper.equals("AUTHORIZATION_FAILED") || upper.equals("VOID");
    }

    private void onRefundProcessed(Order order, Payment payment, BigDecimal amount) {
        if (statusHistoryRepository != null) {
            statusHistoryRepository.save(OrderStatusHistory.builder()
                    .order(order)
                    .status(order.getOrderStatus())
                    .changedAt(LocalDateTime.now())
                    .note("Refund processed via Pine Labs (Refund ID: " + payment.getRefundId() + ")")
                    .updatedBy("PINELABS_REFUND")
                    .build());
        }

        if (notificationService != null && order.getUser() != null) {
            notificationService.createNotification(
                    order.getUser(),
                    "Refund Processed",
                    "Refund of ₹" + amount + " for order " + order.getOrderNumber() + " has been processed.",
                    NotificationType.ORDER_UPDATE
            );
        }

        User user = order.getUser();
        if (user != null && user.getPhone() != null && !user.getPhone().isBlank()) {
            String amt = amount != null ? amount.toString() : "0";
            if (smsService != null) {
                smsService.sendSms(user.getPhone(), SmsTemplate.REFUND_PROCESSED, amt, order.getOrderNumber());
            }
            if (whatsAppService != null) {
                whatsAppService.sendTemplate(user.getPhone(), user.getName(), WhatsAppTemplate.REFUND_PROCESSED,
                        "₹" + amt, order.getOrderNumber());
            }
        }
    }

    private void onPaymentConfirmed(Order order, Payment payment) {
        if (invoiceService != null) {
            invoiceService.assignInvoiceIfMissing(order);
        }

        if (statusHistoryRepository != null) {
            statusHistoryRepository.save(OrderStatusHistory.builder()
                    .order(order)
                    .status(OrderStatus.CONFIRMED)
                    .changedAt(LocalDateTime.now())
                    .note("Online payment verified via Pine Labs (TXN: " + payment.getTxnId() + ")")
                    .updatedBy("PINELABS")
                    .build());
        }

        broadcastTrackingStatus(order, OrderStatus.CONFIRMED, "Payment confirmed! Preparing your order.");

        if (notificationService != null && order.getUser() != null) {
            notificationService.createNotification(
                    order.getUser(),
                    "Payment Successful",
                    "Payment for order " + order.getOrderNumber() + " was successful. Your order is confirmed.",
                    NotificationType.ORDER_UPDATE
            );
        }

        User user = order.getUser();
        if (user != null && user.getPhone() != null && !user.getPhone().isBlank()) {
            String amt = payment.getAmount() != null ? payment.getAmount().toString() : "0";
            if (smsService != null) {
                smsService.sendSms(user.getPhone(), SmsTemplate.ORDER_CONFIRMED, amt, order.getOrderNumber());
            }
            if (whatsAppService != null) {
                whatsAppService.sendOrderConfirmed(user.getPhone(), user.getName(), order.getOrderNumber(), amt);
            }
        }

        if (shiprocketProperties != null && shiprocketProperties.isAutoCreateOnConfirm()
                && shiprocketService != null && shiprocketService.isConfigured()
                && order.getDeliveryType() == DeliveryType.STANDARD) {
            try {
                shiprocketService.dispatchOrder(order.getId(), null);
            } catch (Exception ex) {
                log.warn("Auto Shiprocket dispatch skipped/failed for order {}: {}",
                        order.getOrderNumber(), ex.getMessage());
            }
        }
    }

    private void onPaymentFailed(Order order, Payment payment) {
        // Restore reserved stock once on failure
        if (productVariantRepository != null && order.getOrderItems() != null) {
            for (OrderItem item : order.getOrderItems()) {
                try {
                    ProductVariant variant = productVariantRepository.findForUpdateById(item.getVariant().getId())
                            .orElse(null);
                    if (variant != null) {
                        variant.setStockQty(variant.getStockQty() + item.getQty());
                        if (variant.getStockQty() > 5) {
                            variant.setStockStatus(StockStatus.IN_STOCK);
                        } else if (variant.getStockQty() > 0) {
                            variant.setStockStatus(StockStatus.LIMITED_STOCK);
                        }
                        productVariantRepository.save(variant);
                        if (inventoryLogRepository != null) {
                            inventoryLogRepository.save(InventoryLog.builder()
                                    .variant(variant)
                                    .changeQty(item.getQty())
                                    .reason(InventoryReason.RETURN)
                                    .build());
                        }
                    }
                } catch (Exception ex) {
                    log.warn("Failed to restore stock on payment failure for order {}: {}",
                            order.getOrderNumber(), ex.getMessage());
                }
            }
        }

        if (statusHistoryRepository != null) {
            statusHistoryRepository.save(OrderStatusHistory.builder()
                    .order(order)
                    .status(OrderStatus.PAYMENT_FAILED)
                    .changedAt(LocalDateTime.now())
                    .note("Online payment failed via Pine Labs")
                    .updatedBy("PINELABS")
                    .build());
        }

        broadcastTrackingStatus(order, OrderStatus.PAYMENT_FAILED, "Payment failed for this order.");

        if (notificationService != null && order.getUser() != null) {
            notificationService.createNotification(
                    order.getUser(),
                    "Payment Failed",
                    "Payment for order " + order.getOrderNumber() + " failed. Please place a new order or retry.",
                    NotificationType.ORDER_UPDATE
            );
        }

        User user = order.getUser();
        if (user != null && user.getPhone() != null && !user.getPhone().isBlank()) {
            String amt = payment.getAmount() != null ? payment.getAmount().toString() : "0";
            if (smsService != null) {
                smsService.sendSms(user.getPhone(), SmsTemplate.PAYMENT_FAILED, order.getOrderNumber(), amt, "+919876543210");
            }
            if (whatsAppService != null) {
                whatsAppService.sendTemplate(user.getPhone(), user.getName(), WhatsAppTemplate.PAYMENT_FAILED,
                        order.getOrderNumber(), "₹" + amt);
            }
        }
    }

    private void broadcastTrackingStatus(Order order, OrderStatus status, String message) {
        if (messagingTemplate == null) return;
        try {
            TrackingEventDTO event = TrackingEventDTO.builder()
                    .eventType(TrackingEventType.STATUS_CHANGE)
                    .orderId(order.getId())
                    .orderNumber(order.getOrderNumber())
                    .status(status)
                    .eta(order.getExpectedDeliveryDate())
                    .message(message)
                    .timestamp(LocalDateTime.now())
                    .build();
            if (order.getUser() != null) {
                String principal = order.getUser().getEmail() != null && !order.getUser().getEmail().isBlank()
                        ? order.getUser().getEmail() : order.getUser().getPhone();
                if (principal != null) {
                    messagingTemplate.convertAndSendToUser(principal, "/queue/order-tracking", event);
                }
            }
            messagingTemplate.convertAndSend("/topic/orders/" + order.getId() + "/tracking", event);
        } catch (Exception ex) {
            log.warn("Failed to broadcast payment status event for {}: {}", order.getOrderNumber(), ex.getMessage());
        }
    }

    private ResponseEntity<Map<String, Object>> exchangeWithAuth(String url, HttpMethod method, Object body) {
        String token = pineLabsConfig.getAccessToken();
        try {
            return doExchange(url, method, body, token);
        } catch (HttpStatusCodeException ex) {
            if (ex.getStatusCode() == HttpStatus.UNAUTHORIZED) {
                log.info("Pine Labs token rejected (401), refreshing token and retrying");
                pineLabsConfig.invalidateToken();
                String freshToken = pineLabsConfig.getAccessToken();
                return doExchange(url, method, body, freshToken);
            }
            throw ex;
        }
    }

    private ResponseEntity<Map<String, Object>> doExchange(String url, HttpMethod method, Object body, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(token);
        headers.set("User-Agent", "ManojMobiles/1.0");
        headers.set("Request-ID", UUID.randomUUID().toString());
        headers.set("Request-Timestamp", Instant.now().toString());

        HttpEntity<?> entity = body != null ? new HttpEntity<>(body, headers) : new HttpEntity<>(headers);
        return pineLabsRestTemplate.exchange(url, method, entity, new ParameterizedTypeReference<Map<String, Object>>() {});
    }

    private String resolveCallbackUrl(Order order, String returnUrl) {
        String raw = returnUrl;
        if (raw == null || raw.trim().isEmpty()) {
            String base = pineLabsConfig.getDefaultCallbackUrl();
            if (base != null && !base.isBlank() && order.getId() != null) {
                raw = base.replaceAll("/+$", "") + "/orders/" + order.getId() + "/payment-status";
            }
        }
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        // AWS CloudFront WAF on Pine Labs blocks requests containing "localhost" or "127.0.0.1" (SSRF protection).
        return raw.trim()
                .replace("://localhost", "://lvh.me")
                .replace("://127.0.0.1", "://lvh.me");
    }

    private Map<String, Object> buildCustomerPayload(User user) {
        String fullName = (user.getName() != null && !user.getName().isBlank()) ? user.getName().trim() : "Customer";
        String[] parts = fullName.split("\\s+", 2);
        Map<String, Object> customer = new LinkedHashMap<>();
        customer.put("first_name", parts[0]);
        if (parts.length > 1) {
            customer.put("last_name", parts[1]);
        }
        if (user.getEmail() != null && !user.getEmail().isBlank()) {
            customer.put("email_id", user.getEmail().trim());
        }
        if (user.getPhone() != null && !user.getPhone().isBlank()) {
            String digits = user.getPhone().replaceAll("[^0-9]", "");
            if (digits.length() > 10 && digits.startsWith("91")) {
                digits = digits.substring(digits.length() - 10);
            }
            if (!digits.isBlank()) {
                customer.put("mobile_number", digits);
                customer.put("country_code", "91");
            }
        }
        if (user.getId() != null) {
            customer.put("customer_id", user.getId().toString());
        }
        return customer;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> unwrapData(Map<String, Object> responseBody) {
        Object dataObj = responseBody.get("data");
        if (dataObj instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        return responseBody;
    }

    private String extractString(Map<String, Object> primary, Map<String, Object> fallback, String key) {
        if (primary != null && primary.get(key) != null) {
            return primary.get(key).toString();
        }
        if (fallback != null && fallback.get(key) != null) {
            return fallback.get(key).toString();
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private String extractPaymentMode(Map<String, Object> data) {
        if (data == null) return null;
        if (data.get("payment_mode") != null) return data.get("payment_mode").toString();
        Object paymentsObj = data.get("payments");
        if (paymentsObj instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Map<?, ?> first) {
            Object methodObj = first.get("payment_method");
            String method = methodObj != null ? methodObj.toString() : null;

            Object optionObj = first.get("payment_option");
            if (optionObj instanceof Map<?, ?> option && option.get("card_data") instanceof Map<?, ?> cardData) {
                Object cardType = cardData.get("card_type");
                Object issuer = cardData.get("issuer_name");
                if (cardType != null) {
                    String details = issuer != null ? cardType + " - " + issuer : cardType.toString();
                    return (method != null ? method : "CARD") + " (" + details + ")";
                }
            }
            if (method != null) return method;
        }
        return null;
    }
}
