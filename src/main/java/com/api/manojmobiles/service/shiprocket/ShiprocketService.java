package com.api.manojmobiles.service.shiprocket;

import com.api.manojmobiles.config.ShiprocketProperties;
import com.api.manojmobiles.dto.delivery.TrackingEventDTO;
import com.api.manojmobiles.dto.delivery.TrackingEventType;
import com.api.manojmobiles.dto.shiprocket.ShiprocketDispatchRequestDTO;
import com.api.manojmobiles.dto.shiprocket.ShiprocketDispatchResponseDTO;
import com.api.manojmobiles.dto.shiprocket.ShiprocketServiceabilityResponseDTO;
import com.api.manojmobiles.dto.shiprocket.ShiprocketTrackingResponseDTO;
import com.api.manojmobiles.entity.*;
import com.api.manojmobiles.entity.enums.*;
import com.api.manojmobiles.exception.BadRequestException;
import com.api.manojmobiles.exception.ResourceNotFoundException;
import com.api.manojmobiles.repository.OrderRepository;
import com.api.manojmobiles.repository.OrderStatusHistoryRepository;
import com.api.manojmobiles.repository.PaymentRepository;
import com.api.manojmobiles.service.NotificationService;
import com.api.manojmobiles.service.StoreSettingService;
import com.api.manojmobiles.service.sms.SmsService;
import com.api.manojmobiles.service.sms.SmsTemplate;
import com.api.manojmobiles.service.whatsapp.WhatsAppService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Slf4j
@Service
public class ShiprocketService {

    private static final DateTimeFormatter ORDER_DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final ShiprocketProperties properties;
    private final ShiprocketAuthService authService;
    private final OrderRepository orderRepository;
    private final OrderStatusHistoryRepository statusHistoryRepository;
    private final PaymentRepository paymentRepository;
    private final StoreSettingService storeSettingService;
    private final NotificationService notificationService;
    private final SmsService smsService;
    private final WhatsAppService whatsAppService;
    private final SimpMessagingTemplate messagingTemplate;
    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    public ShiprocketService(
            ShiprocketProperties properties,
            ShiprocketAuthService authService,
            OrderRepository orderRepository,
            OrderStatusHistoryRepository statusHistoryRepository,
            PaymentRepository paymentRepository,
            StoreSettingService storeSettingService,
            NotificationService notificationService,
            SmsService smsService,
            WhatsAppService whatsAppService,
            SimpMessagingTemplate messagingTemplate) {
        this(properties, authService, orderRepository, statusHistoryRepository, paymentRepository,
                storeSettingService, notificationService, smsService, whatsAppService,
                messagingTemplate, createDefaultRestTemplate());
    }

    ShiprocketService(
            ShiprocketProperties properties,
            ShiprocketAuthService authService,
            OrderRepository orderRepository,
            OrderStatusHistoryRepository statusHistoryRepository,
            PaymentRepository paymentRepository,
            StoreSettingService storeSettingService,
            NotificationService notificationService,
            SmsService smsService,
            WhatsAppService whatsAppService,
            SimpMessagingTemplate messagingTemplate,
            RestTemplate restTemplate) {
        this.properties = properties;
        this.authService = authService;
        this.orderRepository = orderRepository;
        this.statusHistoryRepository = statusHistoryRepository;
        this.paymentRepository = paymentRepository;
        this.storeSettingService = storeSettingService;
        this.notificationService = notificationService;
        this.smsService = smsService;
        this.whatsAppService = whatsAppService;
        this.messagingTemplate = messagingTemplate;
        this.restTemplate = restTemplate;
    }

    private static RestTemplate createDefaultRestTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(10_000);
        factory.setReadTimeout(20_000);
        return new RestTemplate(factory);
    }

    public boolean isConfigured() {
        return authService.isConfigured();
    }

    // ─── Serviceability Check ────────────────────────────────────────

    @SuppressWarnings("unchecked")
    public ShiprocketServiceabilityResponseDTO checkServiceability(
            String pickupPincode, String deliveryPincode, Double weightKg, boolean cod) {
        if (!authService.isConfigured()) {
            throw new BadRequestException("Shiprocket integration is disabled or not configured");
        }
        String effectivePickup = resolvePickupPincode(pickupPincode);
        double effectiveWeight = (weightKg != null && weightKg > 0) ? weightKg : properties.getDefaultWeightKg();

        String url = UriComponentsBuilder.fromUriString(properties.getBaseUrl() + "/courier/serviceability/")
                .queryParam("pickup_postcode", effectivePickup)
                .queryParam("delivery_postcode", deliveryPincode.trim())
                .queryParam("weight", effectiveWeight)
                .queryParam("cod", cod ? 1 : 0)
                .toUriString();

        Map<String, Object> body = exchangeWithAuth(url, HttpMethod.GET, null);
        Map<String, Object> data = asMap(body.get("data"));
        Integer recommendedId = asInt(data.get("recommended_courier_company_id"));
        List<Map<String, Object>> rawCouriers = asListOfMaps(data.get("available_courier_companies"));

        List<ShiprocketServiceabilityResponseDTO.CourierOptionDTO> couriers = new ArrayList<>();
        boolean anyCod = false;
        BigDecimal lowestRate = null;
        Integer minDays = null;
        String recommendedName = null;

        for (Map<String, Object> c : rawCouriers) {
            Integer id = asInt(c.get("courier_company_id"));
            String name = asString(c.get("courier_name"));
            BigDecimal rate = asBigDecimal(c.get("rate"));
            Integer days = parseEstimatedDays(c.get("estimated_delivery_days"));
            String etd = asString(c.get("etd"));
            boolean courierCod = Integer.valueOf(1).equals(asInt(c.get("cod")));
            Double rating = asDouble(c.get("rating"));

            if (courierCod) anyCod = true;
            if (rate != null && (lowestRate == null || rate.compareTo(lowestRate) < 0)) {
                lowestRate = rate;
            }
            if (days != null && (minDays == null || days < minDays)) {
                minDays = days;
            }
            if (recommendedId != null && recommendedId.equals(id)) {
                recommendedName = name;
            }

            couriers.add(ShiprocketServiceabilityResponseDTO.CourierOptionDTO.builder()
                    .courierCompanyId(id)
                    .courierName(name)
                    .rate(rate)
                    .estimatedDeliveryDays(days)
                    .etd(etd)
                    .cod(courierCod)
                    .rating(rating)
                    .build());
        }

        couriers.sort(Comparator.comparing(
                ShiprocketServiceabilityResponseDTO.CourierOptionDTO::getRate,
                Comparator.nullsLast(Comparator.naturalOrder())));

        if (recommendedName == null && !couriers.isEmpty()) {
            recommendedId = couriers.get(0).getCourierCompanyId();
            recommendedName = couriers.get(0).getCourierName();
        }

        return ShiprocketServiceabilityResponseDTO.builder()
                .pickupPincode(effectivePickup)
                .deliveryPincode(deliveryPincode)
                .serviceable(!couriers.isEmpty())
                .codAvailable(anyCod)
                .recommendedCourierId(recommendedId)
                .recommendedCourierName(recommendedName)
                .lowestRate(lowestRate)
                .estimatedDeliveryDays(minDays)
                .couriers(couriers)
                .build();
    }

    // ─── Order Creation + AWB + Pickup + Label ───────────────────────

    /**
     * Dispatches an order via Shiprocket (create adhoc order -> assign AWB -> schedule pickup -> generate label).
     * Intentionally not wrapped in a single rollback transaction so Shiprocket IDs persist immediately if a later step fails.
     */
    public ShiprocketDispatchResponseDTO dispatchOrder(UUID orderId, ShiprocketDispatchRequestDTO request) {
        if (!authService.isConfigured()) {
            throw new BadRequestException("Shiprocket integration is disabled or not configured");
        }

        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));

        if (order.getOrderStatus() == OrderStatus.CANCELLED
                || order.getOrderStatus() == OrderStatus.DELIVERED
                || order.getOrderStatus() == OrderStatus.RETURNED
                || order.getOrderStatus() == OrderStatus.PAYMENT_FAILED) {
            throw new BadRequestException("Cannot dispatch order in status: " + order.getOrderStatus());
        }

        if (order.getDeliveryType() == DeliveryType.HYPERLOCAL && order.getShipment() != null) {
            throw new BadRequestException("Order already has a local hyperlocal delivery agent assigned");
        }

        ShiprocketDispatchRequestDTO req = request != null ? request : new ShiprocketDispatchRequestDTO();

        // Step 1: Create Adhoc Order if not already created in Shiprocket
        if (order.getShiprocketOrderId() == null || order.getShiprocketShipmentId() == null) {
            createAdhocOrderInShiprocket(order, req);
            order = orderRepository.save(order);
        }

        // Step 2: Assign AWB (Courier) if requested and not already assigned
        boolean assignAwb = req.getAssignAwb() == null || Boolean.TRUE.equals(req.getAssignAwb());
        if (assignAwb && (order.getTrackingId() == null || order.getTrackingId().isBlank())) {
            assignAwbInShiprocket(order, req.getCourierId());
            order = orderRepository.save(order);
        }

        // Step 3: Schedule Pickup if requested and AWB exists
        boolean pickupScheduled = false;
        boolean schedulePickup = req.getSchedulePickup() == null || Boolean.TRUE.equals(req.getSchedulePickup());
        if (schedulePickup && order.getTrackingId() != null && !order.getTrackingId().isBlank()) {
            pickupScheduled = schedulePickupInShiprocket(order.getShiprocketShipmentId());
        }

        // Step 4: Generate Shipping Label PDF URL if requested and AWB exists
        boolean generateLabel = req.getGenerateLabel() == null || Boolean.TRUE.equals(req.getGenerateLabel());
        if (generateLabel && order.getTrackingId() != null && !order.getTrackingId().isBlank()
                && (order.getShippingLabelUrl() == null || order.getShippingLabelUrl().isBlank())) {
            String labelUrl = generateLabelInShiprocket(order.getShiprocketShipmentId());
            if (labelUrl != null) {
                order.setShippingLabelUrl(labelUrl);
            }
        }

        // Step 5: Transition order to SHIPPED & notify customer once AWB is assigned
        if (order.getTrackingId() != null && !order.getTrackingId().isBlank()
                && (order.getOrderStatus() == OrderStatus.PLACED
                || order.getOrderStatus() == OrderStatus.CONFIRMED
                || order.getOrderStatus() == OrderStatus.PACKED)) {
            order.setOrderStatus(OrderStatus.SHIPPED);
            order.setUpdatedAt(LocalDateTime.now());
            order = orderRepository.save(order);

            String note = "Shipped via " + safeText(order.getCourierPartner(), "Shiprocket")
                    + " (AWB: " + order.getTrackingId() + ")";
            recordHistory(order, OrderStatus.SHIPPED, note, "SHIPROCKET");
            broadcastStatusEvent(order, OrderStatus.SHIPPED, note);
            notifyCustomerShipped(order);
        } else {
            order.setUpdatedAt(LocalDateTime.now());
            order = orderRepository.save(order);
        }

        return ShiprocketDispatchResponseDTO.builder()
                .orderId(order.getId())
                .orderNumber(order.getOrderNumber())
                .shiprocketOrderId(order.getShiprocketOrderId())
                .shiprocketShipmentId(order.getShiprocketShipmentId())
                .awbCode(order.getTrackingId())
                .courierPartner(order.getCourierPartner())
                .labelUrl(order.getShippingLabelUrl())
                .courierTrackingUrl(order.getCourierTrackingUrl())
                .pickupScheduled(pickupScheduled)
                .orderStatus(order.getOrderStatus())
                .shiprocketStatus(order.getShiprocketStatus())
                .message(order.getTrackingId() != null
                        ? "Shiprocket shipment dispatched with AWB " + order.getTrackingId()
                        : "Shiprocket order created (AWB pending)")
                .build();
    }

    public String regenerateLabel(UUID orderId) {
        if (!authService.isConfigured()) {
            throw new BadRequestException("Shiprocket integration is disabled or not configured");
        }
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));
        if (order.getShiprocketShipmentId() == null) {
            throw new BadRequestException("Order has not been pushed to Shiprocket yet");
        }
        String labelUrl = generateLabelInShiprocket(order.getShiprocketShipmentId());
        if (labelUrl == null || labelUrl.isBlank()) {
            throw new BadRequestException("Shiprocket did not return a shipping label URL");
        }
        order.setShippingLabelUrl(labelUrl);
        order.setUpdatedAt(LocalDateTime.now());
        orderRepository.save(order);
        return labelUrl;
    }

    // ─── Tracking ────────────────────────────────────────────────────

    public ShiprocketTrackingResponseDTO trackOrder(UUID orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));
        if (order.getTrackingId() == null || order.getTrackingId().isBlank()) {
            throw new BadRequestException("No AWB tracking number assigned to this order yet");
        }
        return trackByAwb(order.getTrackingId());
    }

    @SuppressWarnings("unchecked")
    public ShiprocketTrackingResponseDTO trackByAwb(String awbCode) {
        if (!authService.isConfigured()) {
            throw new BadRequestException("Shiprocket integration is disabled or not configured");
        }
        String url = properties.getBaseUrl() + "/courier/track/awb/" + awbCode.trim();
        Map<String, Object> body = exchangeWithAuth(url, HttpMethod.GET, null);

        Map<String, Object> trackingData = asMap(body.get("tracking_data"));
        List<Map<String, Object>> shipmentTrack = asListOfMaps(trackingData.get("shipment_track"));
        List<Map<String, Object>> rawActivities = asListOfMaps(trackingData.get("shipment_track_activities"));

        String courierName = null;
        String currentStatus = null;
        String etd = null;
        if (!shipmentTrack.isEmpty()) {
            Map<String, Object> first = shipmentTrack.get(0);
            courierName = asString(first.get("courier_name"));
            currentStatus = asString(first.get("current_status"));
            etd = asString(first.get("edd"));
        }
        String trackUrl = asString(trackingData.get("track_url"));
        if (trackUrl == null || trackUrl.isBlank()) {
            trackUrl = "https://shiprocket.co/tracking/" + awbCode.trim();
        }

        List<ShiprocketTrackingResponseDTO.TrackingActivityDTO> activities = new ArrayList<>();
        for (Map<String, Object> act : rawActivities) {
            activities.add(ShiprocketTrackingResponseDTO.TrackingActivityDTO.builder()
                    .date(asString(act.get("date")))
                    .status(asString(act.get("sr-status-label")) != null
                            ? asString(act.get("sr-status-label"))
                            : asString(act.get("status")))
                    .activity(asString(act.get("activity")))
                    .location(asString(act.get("location")))
                    .build());
        }

        return ShiprocketTrackingResponseDTO.builder()
                .awbCode(awbCode)
                .courierName(courierName)
                .currentStatus(currentStatus)
                .shipmentStatus(asString(trackingData.get("shipment_status")))
                .trackUrl(trackUrl)
                .etd(etd)
                .activities(activities)
                .build();
    }

    // ─── Cancellation Sync ───────────────────────────────────────────

    public void cancelOrderIfSynced(Order order) {
        if (order == null || order.getShiprocketOrderId() == null || !authService.isConfigured()) {
            return;
        }
        try {
            String url = properties.getBaseUrl() + "/orders/cancel";
            Map<String, Object> payload = Map.of("ids", List.of(order.getShiprocketOrderId()));
            exchangeWithAuth(url, HttpMethod.POST, payload);
            order.setShiprocketStatus("CANCELED");
            orderRepository.save(order);
            log.info("Cancelled Shiprocket order {} for local order {}", order.getShiprocketOrderId(), order.getOrderNumber());
        } catch (Exception ex) {
            log.warn("Could not cancel Shiprocket order {} for {}: {}",
                    order.getShiprocketOrderId(), order.getOrderNumber(), ex.getMessage());
        }
    }

    /**
     * Creates a Shiprocket reverse pickup order (`POST /orders/create/return`) when a return is approved.
     * Non-blocking: logs a warning and returns false if Shiprocket rejects or lacks warehouse details.
     */
    public boolean createReverseReturnOrder(ReturnRequest returnReq) {
        if (returnReq == null || returnReq.getReturnShiprocketOrderId() != null || !authService.isConfigured()) {
            return false;
        }
        OrderItem item = returnReq.getOrderItem();
        Order order = item != null ? item.getOrder() : null;
        if (order == null || order.getDeliveryType() != DeliveryType.STANDARD || order.getAddress() == null) {
            return false;
        }

        try {
            Address addr = order.getAddress();
            User user = order.getUser();
            String[] customerName = splitName(addr.getRecipientName() != null && !addr.getRecipientName().isBlank()
                    ? addr.getRecipientName()
                    : (user != null ? user.getName() : null), "Customer");
            String customerPhone = extractPhone10(addr.getPhone() != null && !addr.getPhone().isBlank()
                    ? addr.getPhone()
                    : (user != null ? user.getPhone() : null));
            if (customerPhone == null) {
                log.warn("Skipping Shiprocket reverse pickup for return {}: missing 10-digit customer phone", returnReq.getId());
                return false;
            }

            StoreSetting settings = storeSettingService != null ? storeSettingService.getCurrentSettings() : null;
            String storeName = safeText(settings != null ? settings.getStoreName() : null, "Manoj Mobiles");
            String storeAddress = safeText(settings != null ? settings.getStoreAddress() : null, "Manoj Mobiles Store");
            String storeEmail = safeText(settings != null ? settings.getSupportEmail() : null, "orders@emistore.in");
            String storePhone = extractPhone10(settings != null ? settings.getSupportPhone() : null);
            if (storePhone == null) {
                storePhone = "9876543210";
            }

            ProductVariant v = item.getVariant();
            String itemName = (v != null && v.getProduct() != null ? v.getProduct().getName() + " - " : "")
                    + (v != null ? v.getVariantName() : "Product");

            Map<String, Object> itemMap = new LinkedHashMap<>();
            itemMap.put("name", itemName.length() > 200 ? itemName.substring(0, 200) : itemName);
            itemMap.put("sku", v != null && v.getSku() != null ? v.getSku() : "SKU-DEFAULT");
            itemMap.put("units", item.getQty());
            itemMap.put("selling_price", item.getPrice());

            String suffix = returnReq.getId() != null
                    ? "-" + returnReq.getId().toString().substring(0, 6)
                    : "";
            String pickupAddrLine = safeText(addr.getAddressLine(), "Address");
            if (addr.getLandmark() != null && !addr.getLandmark().isBlank()) {
                pickupAddrLine = pickupAddrLine + ", " + addr.getLandmark().trim();
            }

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("order_id", "RET-" + order.getOrderNumber() + suffix);
            payload.put("order_date", LocalDateTime.now().format(ORDER_DATE_FMT));
            payload.put("pickup_customer_name", customerName[0]);
            payload.put("pickup_last_name", customerName[1]);
            payload.put("pickup_address", pickupAddrLine);
            payload.put("pickup_city", safeText(addr.getCity(), "City"));
            payload.put("pickup_state", safeText(addr.getState(), "State"));
            payload.put("pickup_country", "India");
            payload.put("pickup_pincode", safeText(addr.getPincode(), ""));
            payload.put("pickup_email", user != null && user.getEmail() != null && !user.getEmail().isBlank()
                    ? user.getEmail() : "orders@emistore.in");
            payload.put("pickup_phone", customerPhone);

            payload.put("shipping_customer_name", storeName);
            payload.put("shipping_last_name", "Store");
            payload.put("shipping_address", storeAddress);
            payload.put("shipping_city", "New Delhi");
            payload.put("shipping_state", "Delhi");
            payload.put("shipping_country", "India");
            payload.put("shipping_pincode", resolvePickupPincode(null));
            payload.put("shipping_email", storeEmail);
            payload.put("shipping_phone", storePhone);

            payload.put("order_items", List.of(itemMap));
            payload.put("payment_method", "Prepaid");
            payload.put("sub_total", returnReq.getRefundAmount() != null ? returnReq.getRefundAmount() : item.getSubtotal());
            payload.put("length", properties.getDefaultLengthCm());
            payload.put("breadth", properties.getDefaultBreadthCm());
            payload.put("height", properties.getDefaultHeightCm());
            payload.put("weight", properties.getDefaultWeightKg());

            String url = properties.getBaseUrl() + "/orders/create/return";
            Map<String, Object> resp = exchangeWithAuth(url, HttpMethod.POST, payload);

            Long srOrderId = asLong(resp.get("order_id"));
            Long srShipmentId = asLong(resp.get("shipment_id"));
            String awb = asString(resp.get("awb_code"));

            if (srOrderId != null) {
                returnReq.setReturnShiprocketOrderId(srOrderId);
            }
            if (srShipmentId != null) {
                returnReq.setReturnShiprocketShipmentId(srShipmentId);
            }
            if (awb != null && !awb.isBlank()) {
                returnReq.setReturnAwbCode(awb.trim());
            }
            log.info("Created Shiprocket reverse return order {} (shipment {}) for return {}",
                    srOrderId, srShipmentId, returnReq.getId());
            return srOrderId != null;
        } catch (Exception ex) {
            log.warn("Could not create Shiprocket reverse pickup for return {}: {}", returnReq.getId(), ex.getMessage());
            return false;
        }
    }

    private String[] splitName(String rawName, String fallback) {
        String full = safeText(rawName, fallback).trim();
        String[] parts = full.split("\\s+", 2);
        return new String[]{parts[0], parts.length > 1 ? parts[1] : "."};
    }

    private String extractPhone10(String phone) {
        if (phone == null) return null;
        String digits = phone.replaceAll("[^0-9]", "");
        if (digits.length() > 10) {
            digits = digits.substring(digits.length() - 10);
        }
        return digits.length() == 10 ? digits : null;
    }

    // ─── Webhook Processing ──────────────────────────────────────────

    @Transactional
    public void handleWebhookEvent(Map<String, Object> payload) {
        if (payload == null || payload.isEmpty()) {
            log.info("Shiprocket webhook ping received (empty payload)");
            return;
        }

        String awb = asString(payload.get("awb"));
        Long srOrderId = asLong(payload.get("sr_order_id"));
        if (srOrderId == null) {
            srOrderId = asLong(payload.get("order_id"));
        }
        Long shipmentId = asLong(payload.get("shipment_id"));
        String orderNumber = asString(payload.get("order_id"));

        if (awb == null && srOrderId == null && shipmentId == null && orderNumber == null) {
            log.info("Shiprocket webhook test/unmapped ping received: keys={}", payload.keySet());
            return;
        }

        Optional<Order> orderOpt = Optional.empty();
        if (awb != null && !awb.isBlank()) {
            orderOpt = orderRepository.findByTrackingId(awb.trim());
        }
        if (orderOpt.isEmpty() && srOrderId != null) {
            orderOpt = orderRepository.findByShiprocketOrderId(srOrderId);
        }
        if (orderOpt.isEmpty() && shipmentId != null) {
            orderOpt = orderRepository.findByShiprocketShipmentId(shipmentId);
        }
        if (orderOpt.isEmpty() && orderNumber != null && !orderNumber.isBlank()) {
            orderOpt = orderRepository.findByOrderNumber(orderNumber.trim());
        }

        if (orderOpt.isEmpty()) {
            log.warn("Shiprocket webhook: no matching order found (awb={}, sr_order_id={}, shipment_id={})",
                    awb, srOrderId, shipmentId);
            return;
        }

        Order order = orderOpt.get();
        String rawStatus = asString(payload.get("current_status"));
        if (rawStatus == null || rawStatus.isBlank()) {
            rawStatus = asString(payload.get("shipment_status"));
        }
        String courierName = asString(payload.get("courier_name"));
        String etd = asString(payload.get("etd"));
        if (etd == null) etd = asString(payload.get("edd"));

        if (awb != null && !awb.isBlank() && (order.getTrackingId() == null || order.getTrackingId().isBlank())) {
            order.setTrackingId(awb.trim());
            order.setCourierTrackingUrl("https://shiprocket.co/tracking/" + awb.trim());
        }
        if (courierName != null && !courierName.isBlank()) {
            order.setCourierPartner(courierName.trim());
        }
        if (rawStatus != null && !rawStatus.isBlank()) {
            order.setShiprocketStatus(rawStatus.trim().toUpperCase(Locale.ROOT));
        }

        OrderStatus mappedStatus = mapShiprocketStatus(rawStatus, asInt(payload.get("current_status_id")));
        if (mappedStatus != null && mappedStatus != order.getOrderStatus()) {
            OrderStatus previousStatus = order.getOrderStatus();
            order.setOrderStatus(mappedStatus);
            order.setUpdatedAt(LocalDateTime.now());

            // Settle COD payment upon courier delivery
            if (mappedStatus == OrderStatus.DELIVERED) {
                paymentRepository.findByOrderId(order.getId()).ifPresent(payment -> {
                    if (payment.getMethod() == PaymentMethod.COD && payment.getStatus() != PaymentStatus.SUCCESS) {
                        payment.setStatus(PaymentStatus.SUCCESS);
                        payment.setPaidAt(LocalDateTime.now());
                        paymentRepository.save(payment);
                    }
                });
            }

            orderRepository.save(order);

            String note = "Courier update (" + safeText(order.getCourierPartner(), "Shiprocket") + "): "
                    + safeText(rawStatus, mappedStatus.name());
            recordHistory(order, mappedStatus, note, "SHIPROCKET_WEBHOOK");
            broadcastStatusEvent(order, mappedStatus, note);
            sendLifecycleNotifications(order, mappedStatus, etd);

            log.info("Order {} status updated via Shiprocket webhook: {} -> {} ({})",
                    order.getOrderNumber(), previousStatus, mappedStatus, rawStatus);
        } else {
            order.setUpdatedAt(LocalDateTime.now());
            orderRepository.save(order);
        }
    }

    // ─── Internal API Helpers ────────────────────────────────────────

    private void createAdhocOrderInShiprocket(Order order, ShiprocketDispatchRequestDTO req) {
        User user = order.getUser();
        Address addr = order.getAddress();
        if (addr == null) {
            throw new BadRequestException("Order has no shipping address");
        }

        String fullName = safeText(
                addr.getRecipientName() != null && !addr.getRecipientName().isBlank()
                        ? addr.getRecipientName()
                        : (user != null ? user.getName() : null),
                "Customer");
        String[] nameParts = fullName.trim().split("\\s+", 2);
        String firstName = nameParts[0];
        String lastName = nameParts.length > 1 ? nameParts[1] : ".";

        String preferredPhone = (addr.getPhone() != null && !addr.getPhone().isBlank())
                ? addr.getPhone()
                : (user != null ? user.getPhone() : null);
        String rawPhone = preferredPhone != null ? preferredPhone.replaceAll("[^0-9]", "") : "";
        if (rawPhone.length() > 10) {
            rawPhone = rawPhone.substring(rawPhone.length() - 10);
        }
        if (rawPhone.length() != 10) {
            throw new BadRequestException("Customer 10-digit phone number is required for Shiprocket dispatch");
        }

        List<Map<String, Object>> items = new ArrayList<>();
        if (order.getOrderItems() != null) {
            for (OrderItem item : order.getOrderItems()) {
                ProductVariant v = item.getVariant();
                String itemName = (v != null && v.getProduct() != null ? v.getProduct().getName() + " - " : "")
                        + (v != null ? v.getVariantName() : "Product");
                Map<String, Object> itemMap = new LinkedHashMap<>();
                itemMap.put("name", itemName.length() > 200 ? itemName.substring(0, 200) : itemName);
                itemMap.put("sku", v != null && v.getSku() != null ? v.getSku() : "SKU-DEFAULT");
                itemMap.put("units", item.getQty());
                itemMap.put("selling_price", item.getPrice());
                itemMap.put("discount", 0);
                itemMap.put("tax", 0);
                items.add(itemMap);
            }
        }
        if (items.isEmpty()) {
            throw new BadRequestException("Order has no items to ship");
        }

        Payment payment = paymentRepository.findByOrderId(order.getId()).orElse(null);
        String srPaymentMethod = (payment != null && payment.getMethod() == PaymentMethod.COD) ? "COD" : "Prepaid";

        String pickupLocation = (req.getPickupLocation() != null && !req.getPickupLocation().isBlank())
                ? cleanText(req.getPickupLocation())
                : cleanText(properties.getPickupLocation());

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("order_id", order.getOrderNumber());
        payload.put("order_date", (order.getPlacedAt() != null ? order.getPlacedAt() : LocalDateTime.now()).format(ORDER_DATE_FMT));
        payload.put("pickup_location", pickupLocation);
        payload.put("billing_customer_name", firstName);
        payload.put("billing_last_name", lastName);
        String fullAddressLine = safeText(addr.getAddressLine(), "Address");
        if (addr.getLandmark() != null && !addr.getLandmark().isBlank()) {
            fullAddressLine = fullAddressLine + ", " + addr.getLandmark().trim();
        }
        payload.put("billing_address", fullAddressLine);
        payload.put("billing_city", safeText(addr.getCity(), "City"));
        payload.put("billing_pincode", safeText(addr.getPincode(), ""));
        payload.put("billing_state", safeText(addr.getState(), "State"));
        payload.put("billing_country", "India");
        payload.put("billing_email", user != null && user.getEmail() != null && !user.getEmail().isBlank()
                ? user.getEmail() : "orders@emistore.in");
        payload.put("billing_phone", rawPhone);
        payload.put("shipping_is_billing", true);
        payload.put("order_items", items);
        payload.put("payment_method", srPaymentMethod);
        payload.put("sub_total", order.getTotalAmount());
        payload.put("length", req.getLengthCm() != null ? req.getLengthCm() : properties.getDefaultLengthCm());
        payload.put("breadth", req.getBreadthCm() != null ? req.getBreadthCm() : properties.getDefaultBreadthCm());
        payload.put("height", req.getHeightCm() != null ? req.getHeightCm() : properties.getDefaultHeightCm());
        payload.put("weight", req.getWeightKg() != null ? req.getWeightKg() : properties.getDefaultWeightKg());

        String url = properties.getBaseUrl() + "/orders/create/adhoc";
        Map<String, Object> resp = exchangeWithAuth(url, HttpMethod.POST, payload);

        Long srOrderId = asLong(resp.get("order_id"));
        Long srShipmentId = asLong(resp.get("shipment_id"));
        if (srOrderId == null || srShipmentId == null) {
            throw new BadRequestException("Shiprocket did not return order_id/shipment_id: " + resp);
        }

        order.setShiprocketOrderId(srOrderId);
        order.setShiprocketShipmentId(srShipmentId);
        order.setShiprocketStatus(safeText(asString(resp.get("status")), "NEW"));
        String awb = asString(resp.get("awb_code"));
        if (awb != null && !awb.isBlank()) {
            order.setTrackingId(awb);
            order.setCourierTrackingUrl("https://shiprocket.co/tracking/" + awb);
        }
        log.info("Created Shiprocket order {} (shipment {}) for {}", srOrderId, srShipmentId, order.getOrderNumber());
    }

    private void assignAwbInShiprocket(Order order, Integer courierId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("shipment_id", order.getShiprocketShipmentId());
        if (courierId != null) {
            payload.put("courier_id", courierId);
        }

        String url = properties.getBaseUrl() + "/courier/assign/awb";
        Map<String, Object> resp = exchangeWithAuth(url, HttpMethod.POST, payload);

        Integer assignStatus = asInt(resp.get("awb_assign_status"));
        Map<String, Object> innerResp = asMap(resp.get("response"));
        Map<String, Object> data = asMap(innerResp.get("data"));

        String awbCode = asString(data.get("awb_code"));
        if (awbCode == null || awbCode.isBlank()) {
            awbCode = asString(resp.get("awb_code"));
        }
        String courierName = asString(data.get("courier_name"));
        if (courierName == null || courierName.isBlank()) {
            courierName = asString(resp.get("courier_name"));
        }

        if ((assignStatus != null && assignStatus == 0) || awbCode == null || awbCode.isBlank()) {
            String err = asString(data.get("awb_assign_error"));
            if (err == null) err = asString(resp.get("message"));
            if (err == null) err = "Unable to assign AWB in Shiprocket (check wallet balance or pincode serviceability)";
            throw new BadRequestException(err);
        }

        order.setTrackingId(awbCode.trim());
        order.setCourierPartner(courierName != null ? courierName.trim() : "Shiprocket Courier");
        order.setCourierTrackingUrl("https://shiprocket.co/tracking/" + awbCode.trim());
        order.setShiprocketStatus("AWB ASSIGNED");
        log.info("Assigned AWB {} ({}) for order {}", awbCode, order.getCourierPartner(), order.getOrderNumber());
    }

    private boolean schedulePickupInShiprocket(Long shipmentId) {
        try {
            String url = properties.getBaseUrl() + "/courier/generate/pickup";
            Map<String, Object> payload = Map.of("shipment_id", List.of(shipmentId));
            exchangeWithAuth(url, HttpMethod.POST, payload);
            return true;
        } catch (Exception ex) {
            log.warn("Shiprocket pickup scheduling note for shipment {}: {}", shipmentId, ex.getMessage());
            return false;
        }
    }

    private String generateLabelInShiprocket(Long shipmentId) {
        try {
            String url = properties.getBaseUrl() + "/courier/generate/label";
            Map<String, Object> payload = Map.of("shipment_id", List.of(shipmentId));
            Map<String, Object> resp = exchangeWithAuth(url, HttpMethod.POST, payload);
            String labelUrl = asString(resp.get("label_url"));
            if (labelUrl == null || labelUrl.isBlank()) {
                Map<String, Object> innerResp = asMap(resp.get("response"));
                labelUrl = asString(innerResp.get("label_url"));
            }
            if (labelUrl == null || labelUrl.isBlank()) {
                Map<String, Object> data = asMap(resp.get("data"));
                labelUrl = asString(data.get("label_url"));
            }
            return labelUrl;
        } catch (Exception ex) {
            log.warn("Shiprocket label generation failed for shipment {}: {}", shipmentId, ex.getMessage());
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> exchangeWithAuth(String url, HttpMethod method, Object body) {
        String token = authService.getToken();
        try {
            return doExchange(url, method, body, token);
        } catch (HttpStatusCodeException ex) {
            if (ex.getStatusCode() == HttpStatus.UNAUTHORIZED) {
                log.info("Shiprocket token expired/rejected (401), refreshing token and retrying");
                String freshToken = authService.refreshToken();
                try {
                    return doExchange(url, method, body, freshToken);
                } catch (HttpStatusCodeException retryEx) {
                    throw new BadRequestException(extractShiprocketError(retryEx));
                }
            }
            throw new BadRequestException(extractShiprocketError(ex));
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> doExchange(String url, HttpMethod method, Object body, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(token);
        HttpEntity<?> entity = body != null ? new HttpEntity<>(body, headers) : new HttpEntity<>(headers);
        ResponseEntity<Map> response = restTemplate.exchange(url, method, entity, Map.class);
        return response.getBody() != null ? response.getBody() : Collections.emptyMap();
    }

    @SuppressWarnings("unchecked")
    private String extractShiprocketError(HttpStatusCodeException ex) {
        String raw = ex.getResponseBodyAsString();
        try {
            if (raw != null && !raw.isBlank()) {
                Map<String, Object> errMap = objectMapper.readValue(raw, Map.class);
                Object msg = errMap.get("message");
                Object errors = errMap.get("errors");
                String errorDetail = null;
                if (errors != null) {
                    errorDetail = (msg != null ? msg + " - " : "") + errors;
                } else if (msg != null && !msg.toString().isBlank()) {
                    errorDetail = msg.toString();
                }
                if (errorDetail != null) {
                    if (errorDetail.toLowerCase().contains("pickup location")) {
                        errorDetail += " (Tip: Verify pickup address nickname in Shiprocket Settings -> Pickup Addresses matches '"
                                + cleanText(properties.getPickupLocation()) + "')";
                    }
                    return "Shiprocket error: " + errorDetail;
                }
            }
        } catch (Exception ignored) {
        }
        return "Shiprocket API error (" + ex.getStatusCode().value() + "): " + (raw != null ? raw : ex.getMessage());
    }

    // ─── Status Mapping & Notifications ──────────────────────────────

    OrderStatus mapShiprocketStatus(String currentStatus, Integer statusId) {
        if (currentStatus != null && !currentStatus.isBlank()) {
            String s = currentStatus.trim().toUpperCase(Locale.ROOT);
            if (s.contains("OUT FOR DELIVERY") || s.equals("OFD")) {
                return OrderStatus.OUT_FOR_DELIVERY;
            }
            if (s.equals("DELIVERED") || s.equals("DLVD")) {
                return OrderStatus.DELIVERED;
            }
            if (s.contains("CANCEL")) {
                return OrderStatus.CANCELLED;
            }
            if (s.startsWith("RTO") || s.contains("RETURN")) {
                return OrderStatus.RETURNED;
            }
            if (s.contains("PICKED") || s.contains("TRANSIT") || s.contains("SHIPPED")
                    || s.contains("MANIFEST") || s.contains("DISPATCH") || s.contains("HUB")
                    || s.contains("AWB")) {
                return OrderStatus.SHIPPED;
            }
        }
        if (statusId != null) {
            return switch (statusId) {
                case 6 -> OrderStatus.OUT_FOR_DELIVERY;
                case 7 -> OrderStatus.DELIVERED;
                case 8, 42 -> OrderStatus.CANCELLED;
                case 9, 10, 14, 15, 16, 17 -> OrderStatus.RETURNED;
                case 3, 4, 5, 18, 19, 20, 21, 22, 40 -> OrderStatus.SHIPPED;
                default -> null;
            };
        }
        return null;
    }

    private void notifyCustomerShipped(Order order) {
        User user = order.getUser();
        if (user == null) return;

        String courier = safeText(order.getCourierPartner(), "Courier Partner");
        String trackUrl = safeText(order.getCourierTrackingUrl(), "https://emistore.in/orders/" + order.getId() + "/tracking");
        String etaStr = order.getExpectedDeliveryDate() != null
                ? order.getExpectedDeliveryDate().toLocalDate().toString()
                : "3-5 days";

        notificationService.createNotification(
                user,
                "Order Shipped",
                "Your order " + order.getOrderNumber() + " has been shipped via " + courier + ". AWB: " + order.getTrackingId(),
                NotificationType.ORDER_UPDATE
        );

        if (user.getPhone() != null && !user.getPhone().isBlank()) {
            smsService.sendSms(user.getPhone(), SmsTemplate.ORDER_SHIPPED,
                    order.getOrderNumber(), courier, etaStr, trackUrl);
            whatsAppService.sendOrderShipped(user.getPhone(), user.getName(),
                    order.getOrderNumber(), courier, order.getTrackingId(), trackUrl);
        }
    }

    private void sendLifecycleNotifications(Order order, OrderStatus newStatus, String etd) {
        User user = order.getUser();
        if (user == null) return;

        String phone = user.getPhone();
        String courier = safeText(order.getCourierPartner(), "Courier Partner");
        String trackUrl = safeText(order.getCourierTrackingUrl(), "https://emistore.in/orders/" + order.getId() + "/tracking");

        if (newStatus == OrderStatus.SHIPPED) {
            notifyCustomerShipped(order);
        } else if (newStatus == OrderStatus.OUT_FOR_DELIVERY) {
            notificationService.createNotification(user, "Out for Delivery",
                    "Your order " + order.getOrderNumber() + " is out for delivery via " + courier + ".",
                    NotificationType.ORDER_UPDATE);
            if (phone != null && !phone.isBlank()) {
                String etaText = safeText(etd, "Today");
                smsService.sendSms(phone, SmsTemplate.OUT_FOR_DELIVERY,
                        order.getOrderNumber(), courier, etaText, trackUrl);
                whatsAppService.sendOutForDelivery(phone, user.getName(),
                        order.getOrderNumber(), courier, etaText, trackUrl);
            }
        } else if (newStatus == OrderStatus.DELIVERED) {
            notificationService.createNotification(user, "Order Delivered",
                    "Your order " + order.getOrderNumber() + " has been delivered.",
                    NotificationType.ORDER_UPDATE);
            if (phone != null && !phone.isBlank()) {
                smsService.sendSms(phone, SmsTemplate.ORDER_DELIVERED, order.getOrderNumber());
                whatsAppService.sendOrderDelivered(phone, user.getName(), order.getOrderNumber());
            }
        }
    }

    private void recordHistory(Order order, OrderStatus status, String note, String updatedBy) {
        statusHistoryRepository.save(OrderStatusHistory.builder()
                .order(order)
                .status(status)
                .changedAt(LocalDateTime.now())
                .note(note)
                .updatedBy(updatedBy)
                .build());
    }

    private void broadcastStatusEvent(Order order, OrderStatus status, String message) {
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

            User user = order.getUser();
            if (user != null) {
                String principal = (user.getEmail() != null && !user.getEmail().isBlank())
                        ? user.getEmail() : user.getPhone();
                if (principal != null) {
                    messagingTemplate.convertAndSendToUser(principal, "/queue/order-tracking", event);
                }
            }
            messagingTemplate.convertAndSend("/topic/orders/" + order.getId() + "/tracking", event);
        } catch (Exception ex) {
            log.warn("Failed to broadcast tracking event for {}: {}", order.getOrderNumber(), ex.getMessage());
        }
    }

    private String resolvePickupPincode(String overridePincode) {
        if (overridePincode != null && !overridePincode.isBlank()) {
            return cleanText(overridePincode);
        }
        if (properties.getPickupPincode() != null && !properties.getPickupPincode().isBlank()) {
            return cleanText(properties.getPickupPincode());
        }
        StoreSetting settings = storeSettingService.getCurrentSettings();
        if (settings != null && settings.getStoreAddress() != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\b(\\d{6})\\b").matcher(settings.getStoreAddress());
            if (m.find()) {
                return m.group(1);
            }
        }
        throw new BadRequestException("Pickup pincode is not configured (set SHIPROCKET_PICKUP_PINCODE or pass pickupPincode)");
    }

    // ─── Parsing Helpers ─────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    private Map<String, Object> asMap(Object obj) {
        if (obj instanceof Map<?, ?> m) {
            return (Map<String, Object>) m;
        }
        return Collections.emptyMap();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> asListOfMaps(Object obj) {
        if (obj instanceof List<?> list) {
            List<Map<String, Object>> out = new ArrayList<>();
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    out.add((Map<String, Object>) m);
                }
            }
            return out;
        } else if (obj instanceof Map<?, ?> map) {
            List<Map<String, Object>> out = new ArrayList<>();
            for (Object item : map.values()) {
                if (item instanceof Map<?, ?> m) {
                    out.add((Map<String, Object>) m);
                }
            }
            return out;
        }
        return Collections.emptyList();
    }

    private String asString(Object obj) {
        return obj != null ? obj.toString() : null;
    }

    private Integer asInt(Object obj) {
        if (obj instanceof Number n) return n.intValue();
        if (obj instanceof String s && !s.isBlank()) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) {}
        }
        return null;
    }

    private Long asLong(Object obj) {
        if (obj instanceof Number n) return n.longValue();
        if (obj instanceof String s && !s.isBlank()) {
            try { return Long.parseLong(s.trim()); } catch (NumberFormatException ignored) {}
        }
        return null;
    }

    private Double asDouble(Object obj) {
        if (obj instanceof Number n) return n.doubleValue();
        if (obj instanceof String s && !s.isBlank()) {
            try { return Double.parseDouble(s.trim()); } catch (NumberFormatException ignored) {}
        }
        return null;
    }

    private BigDecimal asBigDecimal(Object obj) {
        if (obj instanceof BigDecimal bd) return bd;
        if (obj instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        if (obj instanceof String s && !s.isBlank()) {
            try { return new BigDecimal(s.trim()); } catch (NumberFormatException ignored) {}
        }
        return null;
    }

    private Integer parseEstimatedDays(Object obj) {
        String s = asString(obj);
        if (s == null || s.isBlank()) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)").matcher(s);
        if (m.find()) {
            try { return Integer.parseInt(m.group(1)); } catch (NumberFormatException ignored) {}
        }
        return null;
    }

    private String safeText(String value, String fallback) {
        return (value != null && !value.isBlank()) ? value : fallback;
    }

    private String cleanText(String value) {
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
