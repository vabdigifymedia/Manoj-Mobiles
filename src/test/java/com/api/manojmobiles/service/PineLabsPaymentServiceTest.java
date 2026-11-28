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
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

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
}
