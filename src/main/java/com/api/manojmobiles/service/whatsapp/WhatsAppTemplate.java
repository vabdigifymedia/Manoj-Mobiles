package com.api.manojmobiles.service.whatsapp;

import lombok.Getter;

import java.util.List;

/**
 * WhatsApp Business API template definitions for Gallabox.
 * <p>
 * Each enum maps to a Meta-approved WhatsApp template on the Gallabox dashboard.
 * Template names and variable keys are placeholders — update them once
 * the actual templates are approved in Gallabox / Meta Business Manager.
 * <p>
 * HOW TO UPDATE:
 * 1. Go to Gallabox Dashboard → Templates → find the approved template
 * 2. Copy the exact "Template Name" (lowercase, underscores)
 * 3. Match bodyVariableKeys to the variable names used in your Gallabox template
 *    (e.g., {{customerName}}, {{orderNumber}} OR "1", "2" if numbered)
 */
@Getter
public enum WhatsAppTemplate {

    // ── Order Lifecycle ──────────────────────────────────────────────
    /** Variables: {{customerName}}, {{orderNumber}}, {{totalAmount}} */
    ORDER_PLACED("order_placed_confirmation",
            List.of("customerName", "orderNumber", "totalAmount"),
            "Hi {{customerName}}, your order {{orderNumber}} of {{totalAmount}} has been placed on Manoj Mobiles! We'll notify you when it ships."),

    /** Variables: {{orderNumber}}, {{paymentAmount}} */
    ORDER_CONFIRMED("order_confirmed",
            List.of("orderNumber", "paymentAmount"),
            "Payment of {{paymentAmount}} received for order {{orderNumber}}. Your order is confirmed!"),

    /** Variables: {{orderNumber}} */
    ORDER_PACKED("order_packed",
            List.of("orderNumber"),
            "Your order {{orderNumber}} is packed and ready for dispatch."),

    /** Variables: {{orderNumber}}, {{courierPartner}}, {{trackingId}}, {{trackingUrl}} */
    ORDER_SHIPPED("order_shipped",
            List.of("orderNumber", "courierPartner", "trackingId", "trackingUrl"),
            "Your order {{orderNumber}} has been shipped via {{courierPartner}}. Tracking ID: {{trackingId}}. Track: {{trackingUrl}}"),

    /** Variables: {{orderNumber}}, {{riderName}}, {{eta}}, {{liveTrackingUrl}} */
    OUT_FOR_DELIVERY("out_for_delivery",
            List.of("orderNumber", "riderName", "eta", "liveTrackingUrl"),
            "Your order {{orderNumber}} is out for delivery by {{riderName}}. ETA: {{eta}}. Live track: {{liveTrackingUrl}}"),

    /** Variables: {{orderNumber}} */
    ORDER_DELIVERED("order_delivered",
            List.of("orderNumber"),
            "Your order {{orderNumber}} has been delivered! Thank you for shopping with Manoj Mobiles."),

    /** Variables: {{orderNumber}}, {{refundAmount}} */
    ORDER_CANCELLED("order_cancelled",
            List.of("orderNumber", "refundAmount"),
            "Your order {{orderNumber}} has been cancelled. Refund of {{refundAmount}} will be processed within 2 business days."),

    // ── Payments ─────────────────────────────────────────────────────
    /** Variables: {{orderNumber}}, {{amount}} */
    PAYMENT_FAILED("payment_failed",
            List.of("orderNumber", "amount"),
            "Payment for order {{orderNumber}} of {{amount}} has failed. Please retry or contact support."),

    // ── OTP & Auth ───────────────────────────────────────────────────
    /** Variables: {{otpCode}} */
    LOGIN_OTP("login_otp",
            List.of("otpCode"),
            "{{otpCode}} is your OTP for Manoj Mobiles. Valid for 2 minutes."),

    /** Variables: {{otpCode}} */
    PHONE_VERIFICATION_OTP("phone_verification_otp",
            List.of("otpCode"),
            "{{otpCode}} is your OTP to verify your phone on Manoj Mobiles."),

    /** Variables: {{otpCode}}, {{orderNumber}} */
    DELIVERY_VERIFICATION_OTP("delivery_verification_otp",
            List.of("otpCode", "orderNumber"),
            "{{otpCode}} is the OTP for delivery of order {{orderNumber}}. Share only with the delivery person."),

    // ── Returns & Refunds ────────────────────────────────────────────
    /** Variables: {{returnId}}, {{orderNumber}} */
    RETURN_REQUEST_RECEIVED("return_request_received",
            List.of("returnId", "orderNumber"),
            "Return request {{returnId}} for order {{orderNumber}} received. We'll review within 24 hours."),

    /** Variables: {{returnId}}, {{orderNumber}} */
    RETURN_APPROVED("return_approved",
            List.of("returnId", "orderNumber"),
            "Return {{returnId}} for order {{orderNumber}} approved. Keep the product ready for pickup."),

    /** Variables: {{returnId}}, {{orderNumber}}, {{reason}} */
    RETURN_REJECTED("return_rejected",
            List.of("returnId", "orderNumber", "reason"),
            "Return {{returnId}} for order {{orderNumber}} rejected. Reason: {{reason}}."),

    /** Variables: {{amount}}, {{orderNumber}} */
    REFUND_PROCESSED("refund_processed",
            List.of("amount", "orderNumber"),
            "Refund of {{amount}} for order {{orderNumber}} processed. Reflects in 5-7 business days."),

    // ── Status Updates (generic) ─────────────────────────────────────
    /** Variables: {{orderNumber}}, {{newStatus}} */
    ORDER_STATUS_UPDATE("order_status_update",
            List.of("orderNumber", "newStatus"),
            "Order {{orderNumber}} status: {{newStatus}}. Track at emistore.in.");

    private final String templateName;
    private final List<String> bodyVariableKeys;
    private final String descriptionHint;

    WhatsAppTemplate(String templateName, List<String> bodyVariableKeys, String descriptionHint) {
        this.templateName = templateName;
        this.bodyVariableKeys = bodyVariableKeys;
        this.descriptionHint = descriptionHint;
    }

    public int getBodyVariableCount() {
        return bodyVariableKeys.size();
    }
}
