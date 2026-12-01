package com.api.manojmobiles.service;

import com.api.manojmobiles.config.PineLabsConfig;
import com.api.manojmobiles.controller.PaymentWebhookController;
import com.api.manojmobiles.dto.ApiResponse;
import com.api.manojmobiles.entity.Order;
import com.api.manojmobiles.entity.Payment;
import com.api.manojmobiles.entity.enums.OrderStatus;
import com.api.manojmobiles.entity.enums.PaymentStatus;
import com.api.manojmobiles.repository.OrderRepository;
import com.api.manojmobiles.repository.PaymentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class PineLabsPaymentServiceTest {

    @Mock
    private PineLabsConfig pineLabsConfig;

    @Mock
    private RestTemplate restTemplate;

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private OrderRepository orderRepository;

    private PineLabsPaymentService pineLabsPaymentService;

    private Order order;
    private Payment payment;

    @BeforeEach
    void setUp() {
        pineLabsPaymentService = new PineLabsPaymentService(
                pineLabsConfig, restTemplate, paymentRepository, orderRepository
        );

        order = new Order();
        order.setOrderNumber("ORD-12345");
        order.setTotalAmount(new BigDecimal("500.00"));
        order.setOrderStatus(OrderStatus.PLACED);

        payment = new Payment();
        payment.setOrder(order);
        payment.setStatus(PaymentStatus.PENDING);
    }

    @Test
    @SuppressWarnings("unchecked")
    void testCreatePaymentOrder_Success() {
        when(pineLabsConfig.getAccessToken()).thenReturn("mock-token");
        when(pineLabsConfig.getBaseUrl()).thenReturn("https://mock-url.com");

        Map<String, Object> mockResponseMap = new HashMap<>();
        mockResponseMap.put("order_id", "pine-order-123");
        mockResponseMap.put("redirect_url", "https://checkout.url");
        ResponseEntity<Map<String, Object>> mockResponseEntity = new ResponseEntity<>(mockResponseMap, HttpStatus.OK);

        ArgumentCaptor<HttpEntity<Map<String, Object>>> entityCaptor = ArgumentCaptor.forClass(HttpEntity.class);
        when(restTemplate.exchange(
                eq("https://mock-url.com/api/checkout/v1/orders"),
                eq(HttpMethod.POST),
                entityCaptor.capture(),
                ArgumentMatchers.<org.springframework.core.ParameterizedTypeReference<Map<String, Object>>>any()
        )).thenReturn(mockResponseEntity);

        String redirectUrl = pineLabsPaymentService.createPaymentOrder(order, payment, "http://localhost:3000/success");

        assertEquals("https://checkout.url", redirectUrl);
        assertEquals("pine-order-123", payment.getPgTransactionId());
        Map<String, Object> sentBody = entityCaptor.getValue().getBody();
        assertNotNull(sentBody);
        assertEquals("http://lvh.me:3000/success", sentBody.get("callback_url"));
        assertEquals("REDIRECT", sentBody.get("integration_mode"));
        verify(paymentRepository, times(1)).save(payment);
    }

    @Test
    void testSyncPaymentStatus_Success() {
        payment.setPgTransactionId("pine-order-123");
        when(paymentRepository.findByPgTransactionId("pine-order-123")).thenReturn(Optional.of(payment));
        when(pineLabsConfig.getAccessToken()).thenReturn("mock-token");
        when(pineLabsConfig.getBaseUrl()).thenReturn("https://mock-url.com");

        Map<String, Object> mockResponseMap = new HashMap<>();
        mockResponseMap.put("status", "CHARGED");
        mockResponseMap.put("order_id", "pine-order-123");
        ResponseEntity<Map<String, Object>> mockResponseEntity = new ResponseEntity<>(mockResponseMap, HttpStatus.OK);

        when(restTemplate.exchange(
                eq("https://mock-url.com/api/pay/v1/orders/pine-order-123"),
                eq(HttpMethod.GET),
                ArgumentMatchers.<HttpEntity<?>>any(),
                ArgumentMatchers.<org.springframework.core.ParameterizedTypeReference<Map<String, Object>>>any()
        )).thenReturn(mockResponseEntity);

        pineLabsPaymentService.syncPaymentStatus("pine-order-123");

        assertEquals(PaymentStatus.SUCCESS, payment.getStatus());
        assertEquals(OrderStatus.CONFIRMED, order.getOrderStatus());
        verify(paymentRepository, times(1)).save(payment);
        verify(orderRepository, times(1)).save(order);

        // Calling again should be idempotent (no second API call or DB write)
        pineLabsPaymentService.syncPaymentStatus("pine-order-123");
        verify(restTemplate, times(1)).exchange(anyString(), eq(HttpMethod.GET), any(), ArgumentMatchers.<org.springframework.core.ParameterizedTypeReference<Map<String, Object>>>any());
    }

    @Test
    void testSyncPaymentStatus_Failed() {
        payment.setPgTransactionId("pine-order-123");
        when(paymentRepository.findByPgTransactionId("pine-order-123")).thenReturn(Optional.of(payment));
        when(pineLabsConfig.getAccessToken()).thenReturn("mock-token");
        when(pineLabsConfig.getBaseUrl()).thenReturn("https://mock-url.com");

        Map<String, Object> mockResponseMap = new HashMap<>();
        mockResponseMap.put("status", "FAILED");
        mockResponseMap.put("order_id", "pine-order-123");
        ResponseEntity<Map<String, Object>> mockResponseEntity = new ResponseEntity<>(mockResponseMap, HttpStatus.OK);

        when(restTemplate.exchange(
                eq("https://mock-url.com/api/pay/v1/orders/pine-order-123"),
                eq(HttpMethod.GET),
                ArgumentMatchers.<HttpEntity<?>>any(),
                ArgumentMatchers.<org.springframework.core.ParameterizedTypeReference<Map<String, Object>>>any()
        )).thenReturn(mockResponseEntity);

        pineLabsPaymentService.syncPaymentStatus("pine-order-123");

        assertEquals(PaymentStatus.FAILED, payment.getStatus());
        assertEquals(OrderStatus.PAYMENT_FAILED, order.getOrderStatus());
        verify(paymentRepository, times(1)).save(payment);
        verify(orderRepository, times(1)).save(order);
    }

    @Test
    void testWebhookController_HandlesNestedDataAndMerchantReference() {
        PineLabsPaymentService mockService = mock(PineLabsPaymentService.class);
        PaymentWebhookController controller = new PaymentWebhookController(mockService);

        ResponseEntity<ApiResponse<Void>> nestedResp = controller.handlePineLabsWebhook(Map.of(
                "event_type", "ORDER_PROCESSED",
                "data", Map.of("order_id", "v1-999-aa")
        ));
        assertEquals(HttpStatus.OK, nestedResp.getStatusCode());
        verify(mockService).syncPaymentStatus("v1-999-aa");

        ResponseEntity<ApiResponse<Void>> refResp = controller.handlePineLabsWebhook(Map.of(
                "data", Map.of("merchant_order_reference", "ORD-20261128-10001")
        ));
        assertEquals(HttpStatus.OK, refResp.getStatusCode());
        verify(mockService).syncPaymentStatusByOrderNumber("ORD-20261128-10001");
    }

    @Test
    @SuppressWarnings("unchecked")
    void testInitiateRefund_PendingThenWebhookSyncToRefunded() {
        order.setId(UUID.randomUUID());
        payment.setPgTransactionId("v1-261130051321-aa-55Kkgs");
        payment.setAmount(new BigDecimal("1.00"));
        payment.setStatus(PaymentStatus.SUCCESS);

        when(pineLabsConfig.getAccessToken()).thenReturn("mock-token");
        when(pineLabsConfig.getBaseUrl()).thenReturn("https://mock-url.com");

        Map<String, Object> refundData = Map.of(
                "order_id", "v1-261130053734-aa-AOCye9",
                "parent_order_id", "v1-261130051321-aa-55Kkgs",
                "type", "REFUND",
                "status", "PENDING"
        );
        ArgumentCaptor<HttpEntity<Map<String, Object>>> entityCaptor = ArgumentCaptor.forClass(HttpEntity.class);
        when(restTemplate.exchange(
                eq("https://mock-url.com/api/pay/v1/refunds/v1-261130051321-aa-55Kkgs"),
                eq(HttpMethod.POST),
                entityCaptor.capture(),
                ArgumentMatchers.<org.springframework.core.ParameterizedTypeReference<Map<String, Object>>>any()
        )).thenReturn(ResponseEntity.ok(Map.of("data", refundData)));

        pineLabsPaymentService.initiateRefund(order, payment, null, order.getId().toString(), "User cancelled", false);

        assertEquals(PaymentStatus.REFUND_PENDING, payment.getStatus());
        assertEquals("v1-261130053734-aa-AOCye9", payment.getRefundId());
        Map<String, Object> sentBody = entityCaptor.getValue().getBody();
        assertNotNull(sentBody);
        assertEquals("SOURCE", sentBody.get("destination"));
        assertEquals(100L, ((Number) ((Map<?, ?>) sentBody.get("order_amount")).get("value")).longValue());

        // Now webhook/poll sync arrives for refund order ID returning PROCESSED
        when(paymentRepository.findByPgTransactionId("v1-261130053734-aa-AOCye9")).thenReturn(Optional.empty());
        when(paymentRepository.findByRefundId("v1-261130053734-aa-AOCye9")).thenReturn(Optional.of(payment));
        when(restTemplate.exchange(
                eq("https://mock-url.com/api/pay/v1/orders/v1-261130053734-aa-AOCye9"),
                eq(HttpMethod.GET),
                ArgumentMatchers.<HttpEntity<?>>any(),
                ArgumentMatchers.<org.springframework.core.ParameterizedTypeReference<Map<String, Object>>>any()
        )).thenReturn(ResponseEntity.ok(Map.of("data", Map.of(
                "order_id", "v1-261130053734-aa-AOCye9",
                "status", "PROCESSED",
                "type", "REFUND"
        ))));

        pineLabsPaymentService.syncPaymentStatus("v1-261130053734-aa-AOCye9");

        assertEquals(PaymentStatus.REFUNDED, payment.getStatus());
        assertNotNull(payment.getRefundedAt());
    }

    @Test
    void testInitiateRefund_Api422MarksRefundFailedWithoutBreakingCancel() {
        order.setId(UUID.randomUUID());
        payment.setPgTransactionId("v1-261130051321-aa-55Kkgs");
        payment.setAmount(new BigDecimal("500.00"));
        payment.setStatus(PaymentStatus.SUCCESS);

        when(pineLabsConfig.getAccessToken()).thenReturn("mock-token");
        when(pineLabsConfig.getBaseUrl()).thenReturn("https://mock-url.com");
        when(restTemplate.exchange(
                eq("https://mock-url.com/api/pay/v1/refunds/v1-261130051321-aa-55Kkgs"),
                eq(HttpMethod.POST),
                ArgumentMatchers.<HttpEntity<?>>any(),
                ArgumentMatchers.<org.springframework.core.ParameterizedTypeReference<Map<String, Object>>>any()
        )).thenThrow(HttpClientErrorException.create(
                HttpStatus.UNPROCESSABLE_ENTITY, "Unprocessable", null,
                "{\"message\":\"Daily sale limit exceeded\"}".getBytes(StandardCharsets.UTF_8),
                StandardCharsets.UTF_8));

        assertDoesNotThrow(() -> pineLabsPaymentService.initiateRefund(
                order, payment, null, order.getId().toString(), "Cancelled", false));
        assertEquals(PaymentStatus.REFUND_FAILED, payment.getStatus());
        verify(paymentRepository, atLeastOnce()).save(payment);
    }

    @Test
    void testExpirePendingOrderIfUnpaid_MarksPaymentFailed() {
        UUID orderId = UUID.randomUUID();
        order.setId(orderId);
        order.setOrderStatus(OrderStatus.PLACED);
        payment.setPgTransactionId("pine-order-pending");
        payment.setStatus(PaymentStatus.PENDING);

        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        when(paymentRepository.findByOrderId(orderId)).thenReturn(Optional.of(payment));
        when(pineLabsConfig.getAccessToken()).thenReturn("mock-token");
        when(pineLabsConfig.getBaseUrl()).thenReturn("https://mock-url.com");
        when(restTemplate.exchange(
                eq("https://mock-url.com/api/pay/v1/orders/pine-order-pending"),
                eq(HttpMethod.GET),
                ArgumentMatchers.<HttpEntity<?>>any(),
                ArgumentMatchers.<org.springframework.core.ParameterizedTypeReference<Map<String, Object>>>any()
        )).thenReturn(ResponseEntity.ok(Map.of("data", Map.of("status", "CREATED"))));

        pineLabsPaymentService.expirePendingOrderIfUnpaid(orderId);

        assertEquals(PaymentStatus.FAILED, payment.getStatus());
        assertEquals(OrderStatus.PAYMENT_FAILED, order.getOrderStatus());
    }

    @Test
    @SuppressWarnings("unchecked")
    void testCreatePaymentOrder_RetryGeneratesUniqueMerchantRefAndSavesAttempt() {
        payment.setPgTransactionId("pine-order-1");
        payment.setStatus(PaymentStatus.FAILED);
        payment.setAttemptCount(null); // Also verify legacy null attemptCount handling

        when(pineLabsConfig.getAccessToken()).thenReturn("mock-token");
        when(pineLabsConfig.getBaseUrl()).thenReturn("https://mock-url.com");

        ArgumentCaptor<HttpEntity<Map<String, Object>>> entityCaptor = ArgumentCaptor.forClass(HttpEntity.class);
        when(restTemplate.exchange(
                eq("https://mock-url.com/api/checkout/v1/orders"),
                eq(HttpMethod.POST),
                entityCaptor.capture(),
                ArgumentMatchers.<org.springframework.core.ParameterizedTypeReference<Map<String, Object>>>any()
        )).thenReturn(ResponseEntity.ok(Map.of(
                "order_id", "pine-order-2",
                "redirect_url", "https://checkout.url/retry-2"
        )));

        String url = pineLabsPaymentService.createPaymentOrder(order, payment, "https://emistore.in/cb");

        assertEquals("https://checkout.url/retry-2", url);
        Map<String, Object> sentBody = entityCaptor.getValue().getBody();
        assertNotNull(sentBody);
        String sentRef = (String) sentBody.get("merchant_order_reference");
        assertNotNull(sentRef);
        assertTrue(sentRef.startsWith("ORD-12345-R2-"));
        assertTrue(sentRef.length() <= 50);
        assertEquals(2, payment.getAttemptCount());
        assertEquals(sentRef, payment.getMerchantOrderReference());
        assertEquals(sentRef, payment.getTxnId());
        assertEquals("pine-order-2", payment.getPgTransactionId());
        assertEquals(PaymentStatus.PENDING, payment.getStatus());
    }

    @Test
    void testSyncPaymentStatusByOrderNumber_MatchesRetryMerchantOrderReference() {
        payment.setPgTransactionId("pine-order-2");
        payment.setMerchantOrderReference("ORD-12345-R2-XYZ123");
        when(paymentRepository.findByMerchantOrderReference("ORD-12345-R2-XYZ123")).thenReturn(Optional.of(payment));
        when(pineLabsConfig.getAccessToken()).thenReturn("mock-token");
        when(pineLabsConfig.getBaseUrl()).thenReturn("https://mock-url.com");
        when(restTemplate.exchange(
                eq("https://mock-url.com/api/pay/v1/orders/pine-order-2"),
                eq(HttpMethod.GET),
                ArgumentMatchers.<HttpEntity<?>>any(),
                ArgumentMatchers.<org.springframework.core.ParameterizedTypeReference<Map<String, Object>>>any()
        )).thenReturn(ResponseEntity.ok(Map.of("data", Map.of("status", "CHARGED", "order_id", "pine-order-2"))));

        pineLabsPaymentService.syncPaymentStatusByOrderNumber("ORD-12345-R2-XYZ123");

        assertEquals(PaymentStatus.SUCCESS, payment.getStatus());
        assertEquals(OrderStatus.CONFIRMED, order.getOrderStatus());
    }

    @Test
    @SuppressWarnings("unchecked")
    void testCreatePaymentOrder_RestrictsToCardWhenBankCardOfferApplied() {
        order.setAppliedBankCardId(UUID.randomUUID());
        order.setTotalAmount(new BigDecimal("45000.00"));

        when(pineLabsConfig.getAccessToken()).thenReturn("mock-token");
        when(pineLabsConfig.getBaseUrl()).thenReturn("https://mock-url.com");

        ArgumentCaptor<HttpEntity<Map<String, Object>>> entityCaptor = ArgumentCaptor.forClass(HttpEntity.class);
        when(restTemplate.exchange(
                eq("https://mock-url.com/api/checkout/v1/orders"),
                eq(HttpMethod.POST),
                entityCaptor.capture(),
                ArgumentMatchers.<org.springframework.core.ParameterizedTypeReference<Map<String, Object>>>any()
        )).thenReturn(ResponseEntity.ok(Map.of(
                "order_id", "pine-card-1",
                "redirect_url", "https://checkout.url/card"
        )));

        pineLabsPaymentService.createPaymentOrder(order, payment, "https://emistore.in/cb");

        Map<String, Object> sentBody = entityCaptor.getValue().getBody();
        assertNotNull(sentBody);
        assertEquals(java.util.List.of("CARD"), sentBody.get("allowed_payment_methods"));
        Map<String, Object> sentAmount = (Map<String, Object>) sentBody.get("order_amount");
        assertEquals(4500000L, sentAmount.get("value"));
    }

    @Test
    void testSyncPaymentStatus_TriggersInvoiceAssignment() {
        InvoiceService mockInvoiceService = mock(InvoiceService.class);
        PineLabsPaymentService svcWithInvoice = new PineLabsPaymentService(
                pineLabsConfig, restTemplate, paymentRepository, orderRepository,
                null, null, null, null, null, null, null, null, null, mockInvoiceService
        );

        payment.setPgTransactionId("pine-order-inv");
        payment.setMerchantOrderReference("ORD-INV-1");
        when(paymentRepository.findByMerchantOrderReference("ORD-INV-1")).thenReturn(Optional.of(payment));
        when(pineLabsConfig.getAccessToken()).thenReturn("mock-token");
        when(pineLabsConfig.getBaseUrl()).thenReturn("https://mock-url.com");
        when(restTemplate.exchange(
                eq("https://mock-url.com/api/pay/v1/orders/pine-order-inv"),
                eq(HttpMethod.GET),
                ArgumentMatchers.<HttpEntity<?>>any(),
                ArgumentMatchers.<org.springframework.core.ParameterizedTypeReference<Map<String, Object>>>any()
        )).thenReturn(ResponseEntity.ok(Map.of("data", Map.of("status", "CHARGED", "order_id", "pine-order-inv"))));

        svcWithInvoice.syncPaymentStatusByOrderNumber("ORD-INV-1");

        verify(mockInvoiceService, times(1)).assignInvoiceIfMissing(order);
    }
}
