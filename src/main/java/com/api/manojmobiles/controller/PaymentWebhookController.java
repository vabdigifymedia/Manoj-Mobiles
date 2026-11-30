package com.api.manojmobiles.controller;

import com.api.manojmobiles.dto.ApiResponse;
import com.api.manojmobiles.service.PineLabsPaymentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api/payment/webhook")
@RequiredArgsConstructor
@Tag(name = "Payment Webhook APIs", description = "Endpoints for payment gateway callbacks")
public class PaymentWebhookController {

    private final PineLabsPaymentService pineLabsPaymentService;

    @GetMapping("/pine-labs")
    @Operation(summary = "Pine Labs webhook health check")
    public ResponseEntity<ApiResponse<Void>> verifyPineLabsWebhook() {
        return ResponseEntity.ok(ApiResponse.success("Pine Labs webhook endpoint active", null));
    }

    /**
     * Pine Labs calls this endpoint after a payment is completed (success or failure).
     * Unauthenticated endpoint; always fetches live authoritative status from Pine Labs API.
     */
    @Operation(summary = "Pine Labs Webhook", description = "Receives payment status updates from Pine Labs")
    @PostMapping("/pine-labs")
    public ResponseEntity<ApiResponse<Void>> handlePineLabsWebhook(
            @RequestBody(required = false) Map<String, Object> payload) {
        log.info("Pine Labs webhook received: {}", payload);

        if (payload == null || payload.isEmpty()) {
            return ResponseEntity.ok(ApiResponse.success("Webhook endpoint active", null));
        }

        String pgOrderId = extractValue(payload, "order_id", "orderId");
        String parentOrderId = extractValue(payload, "parent_order_id", "parentOrderId");
        String merchantRef = extractValue(payload, "merchant_order_reference", "merchantOrderReference");
        String type = extractValue(payload, "type");

        try {
            if (pgOrderId != null && !pgOrderId.isBlank()) {
                try {
                    pineLabsPaymentService.syncPaymentStatus(pgOrderId);
                } catch (Exception ex) {
                    if ("REFUND".equalsIgnoreCase(type) && parentOrderId != null && !parentOrderId.isBlank()) {
                        pineLabsPaymentService.syncRefundByParentOrderId(parentOrderId);
                    } else {
                        throw ex;
                    }
                }
            } else if ("REFUND".equalsIgnoreCase(type) && parentOrderId != null && !parentOrderId.isBlank()) {
                pineLabsPaymentService.syncRefundByParentOrderId(parentOrderId);
            } else if (merchantRef != null && !merchantRef.isBlank()) {
                pineLabsPaymentService.syncPaymentStatusByOrderNumber(merchantRef);
            } else {
                log.warn("Unable to extract order_id or merchant_order_reference from Pine Labs webhook: {}", payload);
            }
        } catch (Exception ex) {
            log.error("Error processing Pine Labs webhook (pgOrderId={}, merchantRef={}): {}",
                    pgOrderId, merchantRef, ex.getMessage(), ex);
        }

        // Always return 200 OK to Pine Labs to prevent endless retries on malformed/ping payloads
        return ResponseEntity.ok(ApiResponse.success("Webhook received", null));
    }

    /**
     * Manual endpoint to sync/check payment status from Pine Labs.
     */
    @Operation(summary = "Manual payment status sync", description = "Manually fetches and syncs payment status from Pine Labs by PG order ID")
    @GetMapping("/pine-labs/sync/{pgOrderId}")
    public ResponseEntity<ApiResponse<Void>> manualSync(@PathVariable String pgOrderId) {
        pineLabsPaymentService.syncPaymentStatus(pgOrderId);
        return ResponseEntity.ok(ApiResponse.success("Payment status synced", null));
    }

    @SuppressWarnings("unchecked")
    private String extractValue(Map<String, Object> payload, String... keys) {
        for (String key : keys) {
            if (payload.get(key) != null && !payload.get(key).toString().isBlank()) {
                return payload.get(key).toString();
            }
        }
        Object dataObj = payload.get("data");
        if (dataObj instanceof Map<?, ?> dataMap) {
            Map<String, Object> nested = (Map<String, Object>) dataMap;
            for (String key : keys) {
                if (nested.get(key) != null && !nested.get(key).toString().isBlank()) {
                    return nested.get(key).toString();
                }
            }
        }
        return null;
    }
}
