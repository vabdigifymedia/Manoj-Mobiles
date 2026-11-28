package com.api.manojmobiles.service.shiprocket;

import com.api.manojmobiles.config.ShiprocketProperties;
import com.api.manojmobiles.controller.CourierWebhookController;
import com.api.manojmobiles.dto.ApiResponse;
import com.api.manojmobiles.dto.shiprocket.ShiprocketDispatchRequestDTO;
import com.api.manojmobiles.dto.shiprocket.ShiprocketDispatchResponseDTO;
import com.api.manojmobiles.dto.shiprocket.ShiprocketServiceabilityResponseDTO;
import com.api.manojmobiles.entity.*;
import com.api.manojmobiles.entity.enums.*;
import com.api.manojmobiles.repository.OrderRepository;
import com.api.manojmobiles.repository.OrderStatusHistoryRepository;
import com.api.manojmobiles.repository.PaymentRepository;
import com.api.manojmobiles.service.NotificationService;
import com.api.manojmobiles.service.StoreSettingService;
import com.api.manojmobiles.service.sms.SmsService;
import com.api.manojmobiles.service.sms.SmsTemplate;
import com.api.manojmobiles.service.whatsapp.WhatsAppService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ShiprocketServiceTest {

    @Mock private ShiprocketAuthService authService;
    @Mock private OrderRepository orderRepository;
    @Mock private OrderStatusHistoryRepository statusHistoryRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private StoreSettingService storeSettingService;
    @Mock private NotificationService notificationService;
    @Mock private SmsService smsService;
    @Mock private WhatsAppService whatsAppService;
    @Mock private SimpMessagingTemplate messagingTemplate;
    @Mock private RestTemplate restTemplate;

    private ShiprocketProperties properties;
    private ShiprocketService shiprocketService;

    @BeforeEach
    void setUp() {
        properties = new ShiprocketProperties();
        properties.setEnabled(true);
        properties.setBaseUrl("https://apiv2.shiprocket.in/v1/external");
        properties.setEmail("api@manojmobiles.com");
        properties.setPassword("secret");
        properties.setPickupLocation("Primary");
        properties.setPickupPincode("201301");
        properties.setWebhookSecret("test-webhook-secret");

        lenient().when(authService.isConfigured()).thenReturn(true);
        lenient().when(authService.getToken()).thenReturn("mock-jwt-token");

        shiprocketService = new ShiprocketService(
                properties, authService, orderRepository, statusHistoryRepository,
                paymentRepository, storeSettingService, notificationService,
                smsService, whatsAppService, messagingTemplate, restTemplate
        );
    }

    @Test
    @DisplayName("dispatchOrder creates adhoc order, assigns AWB, schedules pickup, generates label and notifies customer")
    void dispatchOrder_fullFlow_updatesOrderAndNotifies() {
        UUID orderId = UUID.randomUUID();
        User customer = User.builder()
                .id(UUID.randomUUID())
                .name("Ankur Sharma")
                .email("ankur@example.com")
                .phone("9876543210")
                .build();
        Address address = Address.builder()
                .addressLine("123 MG Road")
                .city("Pune")
                .state("Maharashtra")
                .pincode("411001")
                .build();
        Product product = new Product();
        product.setName("Galaxy S25");
        ProductVariant variant = new ProductVariant();
        variant.setProduct(product);
        variant.setVariantName("256GB Black");
        variant.setSku("GS25-256-BLK");

        OrderItem item = OrderItem.builder()
                .variant(variant)
                .qty(1)
                .price(BigDecimal.valueOf(74999))
                .subtotal(BigDecimal.valueOf(74999))
                .build();

        Order order = Order.builder()
                .id(orderId)
                .orderNumber("ORD-20261128-10001")
                .user(customer)
                .address(address)
                .deliveryType(DeliveryType.STANDARD)
                .orderStatus(OrderStatus.CONFIRMED)
                .totalAmount(BigDecimal.valueOf(74999))
                .placedAt(LocalDateTime.now())
                .orderItems(List.of(item))
                .build();

        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        when(paymentRepository.findByOrderId(orderId)).thenReturn(Optional.of(
                Payment.builder().order(order).method(PaymentMethod.PINELABS).status(PaymentStatus.SUCCESS).build()));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        // 1. /orders/create/adhoc
        when(restTemplate.exchange(
                eq("https://apiv2.shiprocket.in/v1/external/orders/create/adhoc"),
                eq(HttpMethod.POST), any(HttpEntity.class), eq(Map.class)))
                .thenReturn(ResponseEntity.ok(Map.of(
                        "order_id", 900101L,
                        "shipment_id", 800202L,
                        "status", "NEW"
                )));

        // 2. /courier/assign/awb
        when(restTemplate.exchange(
                eq("https://apiv2.shiprocket.in/v1/external/courier/assign/awb"),
                eq(HttpMethod.POST), any(HttpEntity.class), eq(Map.class)))
                .thenReturn(ResponseEntity.ok(Map.of(
                        "awb_assign_status", 1,
                        "response", Map.of("data", Map.of(
                                "awb_code", "AWB123456789",
                                "courier_name", "Delhivery Air"
                        ))
                )));

        // 3. /courier/generate/pickup
        when(restTemplate.exchange(
                eq("https://apiv2.shiprocket.in/v1/external/courier/generate/pickup"),
                eq(HttpMethod.POST), any(HttpEntity.class), eq(Map.class)))
                .thenReturn(ResponseEntity.ok(Map.of("pickup_status", 1)));

        // 4. /courier/generate/label
        when(restTemplate.exchange(
                eq("https://apiv2.shiprocket.in/v1/external/courier/generate/label"),
                eq(HttpMethod.POST), any(HttpEntity.class), eq(Map.class)))
                .thenReturn(ResponseEntity.ok(Map.of(
                        "label_created", 1,
                        "label_url", "https://cdn.shiprocket.in/labels/800202.pdf"
                )));

        ShiprocketDispatchResponseDTO resp = shiprocketService.dispatchOrder(orderId, new ShiprocketDispatchRequestDTO());

        assertEquals(900101L, resp.getShiprocketOrderId());
        assertEquals(800202L, resp.getShiprocketShipmentId());
        assertEquals("AWB123456789", resp.getAwbCode());
        assertEquals("Delhivery Air", resp.getCourierPartner());
        assertEquals("https://cdn.shiprocket.in/labels/800202.pdf", resp.getLabelUrl());
        assertEquals(OrderStatus.SHIPPED, resp.getOrderStatus());
        assertTrue(resp.isPickupScheduled());

        verify(smsService).sendSms(eq("9876543210"), eq(SmsTemplate.ORDER_SHIPPED),
                eq("ORD-20261128-10001"), eq("Delhivery Air"), anyString(), contains("AWB123456789"));
        verify(whatsAppService).sendOrderShipped(eq("9876543210"), eq("Ankur Sharma"),
                eq("ORD-20261128-10001"), eq("Delhivery Air"), eq("AWB123456789"), contains("AWB123456789"));
    }

    @Test
    @DisplayName("handleWebhookEvent settles COD payment and marks order DELIVERED")
    void handleWebhookEvent_delivered_settlesCodAndUpdatesStatus() {
        UUID orderId = UUID.randomUUID();
        User customer = User.builder().id(UUID.randomUUID()).name("Ravi").phone("9988776655").email("ravi@example.com").build();
        Order order = Order.builder()
                .id(orderId)
                .orderNumber("ORD-20261128-20002")
                .user(customer)
                .deliveryType(DeliveryType.STANDARD)
                .orderStatus(OrderStatus.OUT_FOR_DELIVERY)
                .trackingId("AWB999888")
                .courierPartner("BlueDart")
                .build();
        Payment codPayment = Payment.builder()
                .id(UUID.randomUUID())
                .order(order)
                .method(PaymentMethod.COD)
                .status(PaymentStatus.PENDING)
                .amount(BigDecimal.valueOf(19999))
                .build();

        when(orderRepository.findByTrackingId("AWB999888")).thenReturn(Optional.of(order));
        when(paymentRepository.findByOrderId(orderId)).thenReturn(Optional.of(codPayment));

        Map<String, Object> webhookPayload = Map.of(
                "awb", "AWB999888",
                "current_status", "DELIVERED",
                "current_status_id", 7,
                "courier_name", "BlueDart"
        );

        shiprocketService.handleWebhookEvent(webhookPayload);

        assertEquals(OrderStatus.DELIVERED, order.getOrderStatus());
        assertEquals(PaymentStatus.SUCCESS, codPayment.getStatus());
        assertNotNull(codPayment.getPaidAt());
        verify(paymentRepository).save(codPayment);
        verify(whatsAppService).sendOrderDelivered("9988776655", "Ravi", "ORD-20261128-20002");
    }

    @Test
    @DisplayName("checkServiceability parses courier options sorted by lowest rate")
    void checkServiceability_returnsSortedCouriers() {
        Map<String, Object> apiResponse = Map.of(
                "data", Map.of(
                        "recommended_courier_company_id", 51,
                        "available_courier_companies", List.of(
                                Map.of("courier_company_id", 10, "courier_name", "BlueDart", "rate", 140.0,
                                        "estimated_delivery_days", "3", "etd", "2026-12-01", "cod", 1, "rating", 4.5),
                                Map.of("courier_company_id", 51, "courier_name", "Xpressbees", "rate", 72.5,
                                        "estimated_delivery_days", "4", "etd", "2026-12-02", "cod", 1, "rating", 4.2)
                        )
                )
        );

        when(restTemplate.exchange(contains("/courier/serviceability/"), eq(HttpMethod.GET),
                any(HttpEntity.class), eq(Map.class))).thenReturn(ResponseEntity.ok(apiResponse));

        ShiprocketServiceabilityResponseDTO result = shiprocketService.checkServiceability("201301", "411001", 0.5, true);

        assertTrue(result.isServiceable());
        assertTrue(result.isCodAvailable());
        assertEquals(51, result.getRecommendedCourierId());
        assertEquals("Xpressbees", result.getRecommendedCourierName());
        assertEquals(0, BigDecimal.valueOf(72.5).compareTo(result.getLowestRate()));
        assertEquals(3, result.getEstimatedDeliveryDays());
        assertEquals(2, result.getCouriers().size());
        assertEquals("Xpressbees", result.getCouriers().get(0).getCourierName());
    }

    @Test
    @DisplayName("CourierWebhookController enforces x-api-key and allows valid pings")
    void webhookController_validatesSecretHeader() {
        CourierWebhookController controller = new CourierWebhookController(shiprocketService, properties);

        ResponseEntity<ApiResponse<Void>> unauthorized = controller.handleCourierWebhook("wrong-key", Map.of());
        assertEquals(HttpStatus.UNAUTHORIZED, unauthorized.getStatusCode());

        ResponseEntity<ApiResponse<Void>> validPing = controller.handleCourierWebhook("test-webhook-secret", Map.of());
        assertEquals(HttpStatus.OK, validPing.getStatusCode());

        ResponseEntity<ApiResponse<Void>> health = controller.verifyCourierWebhook();
        assertEquals(HttpStatus.OK, health.getStatusCode());
    }
}
