package com.api.manojmobiles.controller;

import com.api.manojmobiles.config.ShiprocketProperties;
import com.api.manojmobiles.dto.ApiResponse;
import com.api.manojmobiles.service.shiprocket.ShiprocketService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api/webhooks")
@RequiredArgsConstructor
@Tag(name = "Courier Webhook APIs", description = "Public webhook endpoints for external courier tracking updates")
public class CourierWebhookController {

    private final ShiprocketService shiprocketService;
    private final ShiprocketProperties shiprocketProperties;

    @GetMapping("/courier")
    @Operation(summary = "Courier webhook health check")
    public ResponseEntity<ApiResponse<Void>> verifyCourierWebhook() {
        return ResponseEntity.ok(ApiResponse.success("Courier webhook endpoint active", null));
    }

    @PostMapping("/courier")
    @Operation(summary = "Courier tracking webhook", description = "Receives real-time shipment status updates from Shiprocket")
    public ResponseEntity<ApiResponse<Void>> handleCourierWebhook(
            @RequestHeader(value = "x-api-key", required = false) String apiKeyHeader,
            @RequestBody(required = false) Map<String, Object> payload) {

        String configuredSecret = cleanSecret(shiprocketProperties.getWebhookSecret());
        if (configuredSecret != null && !configuredSecret.isBlank()) {
            if (apiKeyHeader == null || !MessageDigest.isEqual(
                    configuredSecret.getBytes(StandardCharsets.UTF_8),
                    apiKeyHeader.trim().getBytes(StandardCharsets.UTF_8))) {
                log.warn("Rejected courier webhook due to invalid/missing x-api-key");
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .body(ApiResponse.error("Invalid webhook token"));
            }
        }

        try {
            shiprocketService.handleWebhookEvent(payload);
        } catch (Exception ex) {
            log.error("Error processing courier webhook payload: {}", ex.getMessage(), ex);
        }

        return ResponseEntity.ok(ApiResponse.success("Webhook received", null));
    }

    private static String cleanSecret(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        if ((trimmed.startsWith("'") && trimmed.endsWith("'")) || (trimmed.startsWith("\"") && trimmed.endsWith("\""))) {
            if (trimmed.length() >= 2) {
                trimmed = trimmed.substring(1, trimmed.length() - 1).trim();
            }
        }
        return trimmed;
    }
}
