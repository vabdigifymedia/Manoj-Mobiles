package com.api.manojmobiles.service.whatsapp;

import com.api.manojmobiles.config.GallaboxProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.*;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.*;

/**
 * WhatsApp messaging service via Gallabox Developer API.
 * <p>
 * Endpoint: POST {baseUrl}/messages/whatsapp (default: https://server.gallabox.com/devapi/messages/whatsapp)
 * Headers: apiKey, apiSecret, Content-Type: application/json
 * <p>
 * All calls are @Async so order/auth processing is never blocked.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WhatsAppService {

    private final GallaboxProperties properties;
    private final RestTemplate gallaboxRestTemplate = new RestTemplate();

    // ─── Core Template Dispatch ──────────────────────────────────────

    /**
     * Send a WhatsApp template message via Gallabox using the template's defined variable keys.
     *
     * @param phone        Customer phone (10-digit or with 91 prefix)
     * @param customerName Recipient display name
     * @param template     The WhatsAppTemplate enum
     * @param values       Ordered values matching template.getBodyVariableKeys()
     */
    @Async
    public void sendTemplate(String phone, String customerName, WhatsAppTemplate template, String... values) {
        Map<String, String> bodyValues = new LinkedHashMap<>();
        List<String> keys = template.getBodyVariableKeys();
        for (int i = 0; i < keys.size(); i++) {
            String val = (values != null && i < values.length && values[i] != null) ? values[i] : "";
            bodyValues.put(keys.get(i), val);
        }
        sendTemplateInternal(phone, customerName, template.getTemplateName(), bodyValues);
    }

    /**
     * Send a WhatsApp template message via Gallabox with explicit key-value bodyVariables.
     */
    @Async
    public void sendTemplate(String phone, String customerName, WhatsAppTemplate template, Map<String, String> bodyValues) {
        sendTemplateInternal(phone, customerName, template.getTemplateName(), bodyValues != null ? bodyValues : Collections.emptyMap());
    }

    private void sendTemplateInternal(String phone, String customerName, String templateName, Map<String, String> bodyValues) {
        if (!properties.isEnabled()) {
            log.debug("WhatsApp disabled, skipping template '{}' to {}", templateName, maskPhone(phone));
            return;
        }
        if (isBlank(properties.getApiKey()) || isBlank(properties.getApiSecret()) || isBlank(properties.getChannelId())) {
            log.warn("WhatsApp skipped: Gallabox credentials (apiKey/apiSecret/channelId) not configured. Template: {}", templateName);
            return;
        }
        if (isBlank(phone)) {
            log.warn("WhatsApp skipped: phone number is null/empty for template '{}'", templateName);
            return;
        }

        try {
            String formattedPhone = formatPhone(phone);
            String url = properties.getBaseUrl() + "/messages/whatsapp";

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("apiKey", properties.getApiKey());
            headers.set("apiSecret", properties.getApiSecret());

            Map<String, Object> templateObj = new LinkedHashMap<>();
            templateObj.put("templateName", templateName);
            if (!bodyValues.isEmpty()) {
                templateObj.put("bodyValues", bodyValues);
            }

            Map<String, Object> whatsappObj = new LinkedHashMap<>();
            whatsappObj.put("type", "template");
            whatsappObj.put("template", templateObj);

            Map<String, Object> recipientObj = new LinkedHashMap<>();
            recipientObj.put("name", !isBlank(customerName) ? customerName : "Customer");
            recipientObj.put("phone", formattedPhone);

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("channelId", properties.getChannelId());
            payload.put("channelType", "whatsapp");
            payload.put("recipient", recipientObj);
            payload.put("whatsapp", whatsappObj);

            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(payload, headers);
            log.info("Sending WhatsApp '{}' to {} with {} vars", templateName, maskPhone(formattedPhone), bodyValues.size());

            ResponseEntity<String> response = gallaboxRestTemplate.postForEntity(url, entity, String.class);

            if (response.getStatusCode().is2xxSuccessful()) {
                log.info("WhatsApp sent OK to {} [{}]", maskPhone(formattedPhone), templateName);
            } else {
                log.error("WhatsApp FAIL to {} [{}] status={} body={}", maskPhone(formattedPhone),
                        templateName, response.getStatusCode(), response.getBody());
            }
        } catch (Exception e) {
            log.error("WhatsApp exception for '{}' to {}: {}", templateName, maskPhone(phone), e.getMessage());
        }
    }

    // ─── Convenience Helpers ─────────────────────────────────────────

    /** Order placed: customerName, orderNumber, totalAmount */
    @Async
    public void sendOrderPlaced(String phone, String customerName, String orderNumber, String amount) {
        String safeName = !isBlank(customerName) ? customerName : "Customer";
        String safeAmount = amount != null ? "₹" + amount : "₹0";
        sendTemplate(phone, safeName, WhatsAppTemplate.ORDER_PLACED, safeName, orderNumber, safeAmount);
    }

    /** Order confirmed (payment received): orderNumber, paymentAmount */
    @Async
    public void sendOrderConfirmed(String phone, String customerName, String orderNumber, String amount) {
        String safeAmount = amount != null ? "₹" + amount : "₹0";
        sendTemplate(phone, customerName, WhatsAppTemplate.ORDER_CONFIRMED, orderNumber, safeAmount);
    }

    /** Order shipped: orderNumber, courierPartner, trackingId, trackingUrl */
    @Async
    public void sendOrderShipped(String phone, String customerName, String orderNumber,
                                 String courierPartner, String trackingId, String trackingUrl) {
        sendTemplate(phone, customerName, WhatsAppTemplate.ORDER_SHIPPED,
                orderNumber, courierPartner, trackingId, trackingUrl);
    }

    /** Out for delivery with live tracking link: orderNumber, riderName, eta, liveTrackingUrl */
    @Async
    public void sendOutForDelivery(String phone, String customerName, String orderNumber,
                                   String riderName, String eta, String liveTrackingUrl) {
        sendTemplate(phone, customerName, WhatsAppTemplate.OUT_FOR_DELIVERY,
                orderNumber, riderName, eta, liveTrackingUrl);
    }

    /** Order delivered: orderNumber */
    @Async
    public void sendOrderDelivered(String phone, String customerName, String orderNumber) {
        sendTemplate(phone, customerName, WhatsAppTemplate.ORDER_DELIVERED, orderNumber);
    }

    /** Order cancelled: orderNumber, refundAmount */
    @Async
    public void sendOrderCancelled(String phone, String customerName, String orderNumber, String refundAmount) {
        String safeRefund = refundAmount != null ? "₹" + refundAmount : "₹0";
        sendTemplate(phone, customerName, WhatsAppTemplate.ORDER_CANCELLED, orderNumber, safeRefund);
    }

    /** Login OTP */
    @Async
    public void sendLoginOtp(String phone, String otp) {
        sendTemplate(phone, "Customer", WhatsAppTemplate.LOGIN_OTP, otp);
    }

    /** Delivery verification OTP */
    @Async
    public void sendDeliveryOtp(String phone, String customerName, String otp, String orderNumber) {
        sendTemplate(phone, customerName, WhatsAppTemplate.DELIVERY_VERIFICATION_OTP, otp, orderNumber);
    }

    /** Generic order status update: orderNumber, newStatus */
    @Async
    public void sendStatusUpdate(String phone, String customerName, String orderNumber, String newStatus) {
        sendTemplate(phone, customerName, WhatsAppTemplate.ORDER_STATUS_UPDATE, orderNumber, newStatus);
    }

    // ─── Utilities ───────────────────────────────────────────────────

    private String formatPhone(String phone) {
        String cleaned = phone.replaceAll("[^0-9]", "");
        if (cleaned.length() == 10) {
            return "91" + cleaned;
        }
        return cleaned;
    }

    private String maskPhone(String phone) {
        if (phone == null || phone.length() < 6) return "******";
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 3);
    }

    private boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
