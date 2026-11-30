package com.api.manojmobiles.service;

import com.api.manojmobiles.dto.returnreq.CreateReturnRequestDTO;
import com.api.manojmobiles.dto.returnreq.ReturnRequestResponseDTO;
import com.api.manojmobiles.dto.returnreq.UpdateReturnStatusRequestDTO;
import com.api.manojmobiles.entity.*;
import com.api.manojmobiles.entity.enums.*;
import com.api.manojmobiles.exception.BadRequestException;
import com.api.manojmobiles.repository.*;
import com.api.manojmobiles.service.shiprocket.ShiprocketService;
import com.api.manojmobiles.service.sms.SmsService;
import com.api.manojmobiles.service.sms.SmsTemplate;
import com.api.manojmobiles.service.whatsapp.WhatsAppService;
import com.api.manojmobiles.service.whatsapp.WhatsAppTemplate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ReturnServiceTest {

    @Mock private ReturnRequestRepository returnRequestRepository;
    @Mock private OrderItemRepository orderItemRepository;
    @Mock private UserRepository userRepository;
    @Mock private ProductVariantRepository productVariantRepository;
    @Mock private InventoryLogRepository inventoryLogRepository;
    @Mock private ShipmentRepository shipmentRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private PineLabsPaymentService pineLabsPaymentService;
    @Mock private OrderStatusHistoryRepository orderStatusHistoryRepository;
    @Mock private NotificationService notificationService;
    @Mock private SmsService smsService;
    @Mock private WhatsAppService whatsAppService;
    @Mock private ShiprocketService shiprocketService;
    @Mock private StoreSettingService storeSettingService;

    @InjectMocks
    private ReturnService returnService;

    private User customer;
    private Order order;
    private ProductVariant variant;
    private OrderItem orderItem;

    @BeforeEach
    void setUp() {
        customer = User.builder()
                .id(UUID.randomUUID())
                .name("Ankur Sharma")
                .email("ankur@example.com")
                .phone("9876543210")
                .build();

        Product product = new Product();
        product.setId(UUID.randomUUID());
        product.setName("Galaxy S25");
        product.setIsReturnable(true);
        product.setReturnPolicyDays(7);

        variant = new ProductVariant();
        variant.setId(UUID.randomUUID());
        variant.setProduct(product);
        variant.setVariantName("256GB Black");
        variant.setSku("GS25-256-BLK");
        variant.setStockQty(3);
        variant.setStockStatus(StockStatus.LIMITED_STOCK);

        order = Order.builder()
                .id(UUID.randomUUID())
                .orderNumber("ORD-20261130-55555")
                .user(customer)
                .deliveryType(DeliveryType.STANDARD)
                .orderStatus(OrderStatus.DELIVERED)
                .updatedAt(LocalDateTime.now().minusDays(2))
                .build();

        orderItem = OrderItem.builder()
                .id(UUID.randomUUID())
                .order(order)
                .variant(variant)
                .qty(1)
                .price(BigDecimal.valueOf(74999))
                .subtotal(BigDecimal.valueOf(74999))
                .build();
    }

    @Test
    @DisplayName("createReturnRequest works for STANDARD Shiprocket orders without a local Shipment row")
    void createReturnRequest_standardOrderWithoutShipment_succeeds() {
        when(userRepository.findByEmail("ankur@example.com")).thenReturn(Optional.of(customer));
        when(orderItemRepository.findById(orderItem.getId())).thenReturn(Optional.of(orderItem));
        when(shipmentRepository.findByOrderId(order.getId())).thenReturn(Optional.empty());
        when(orderStatusHistoryRepository.findByOrderIdOrderByChangedAtAsc(order.getId())).thenReturn(List.of(
                OrderStatusHistory.builder()
                        .order(order)
                        .status(OrderStatus.DELIVERED)
                        .changedAt(LocalDateTime.now().minusDays(2))
                        .build()
        ));
        when(returnRequestRepository.existsByOrderItemIdAndStatusNot(orderItem.getId(), ReturnStatus.REJECTED))
                .thenReturn(false);
        when(returnRequestRepository.save(any(ReturnRequest.class))).thenAnswer(inv -> {
            ReturnRequest r = inv.getArgument(0);
            r.setId(UUID.randomUUID());
            return r;
        });

        CreateReturnRequestDTO req = new CreateReturnRequestDTO();
        req.setOrderItemId(orderItem.getId());
        req.setReason("Screen flickering");

        ReturnRequestResponseDTO resp = returnService.createReturnRequest("ankur@example.com", req);

        assertNotNull(resp.getId());
        assertEquals(ReturnStatus.REQUESTED, resp.getStatus());
        assertEquals("Ankur Sharma", resp.getCustomerName());
        assertEquals("9876543210", resp.getCustomerPhone());
        assertEquals("GS25-256-BLK", resp.getSku());
        assertEquals(1, resp.getQty());
        verify(smsService).sendSms(eq("9876543210"), eq(SmsTemplate.RETURN_REQUEST_RECEIVED),
                eq("ORD-20261130-55555"), eq("24"), anyString());
        verify(whatsAppService).sendTemplate(eq("9876543210"), eq("Ankur Sharma"),
                eq(WhatsAppTemplate.RETURN_REQUEST_RECEIVED), anyString(), eq("ORD-20261130-55555"));
    }

    @Test
    @DisplayName("createReturnRequest rejects return when return policy window has expired")
    void createReturnRequest_expiredWindow_throwsBadRequest() {
        when(userRepository.findByEmail("ankur@example.com")).thenReturn(Optional.of(customer));
        when(orderItemRepository.findById(orderItem.getId())).thenReturn(Optional.of(orderItem));
        when(shipmentRepository.findByOrderId(order.getId())).thenReturn(Optional.empty());
        when(orderStatusHistoryRepository.findByOrderIdOrderByChangedAtAsc(order.getId())).thenReturn(List.of(
                OrderStatusHistory.builder()
                        .order(order)
                        .status(OrderStatus.DELIVERED)
                        .changedAt(LocalDateTime.now().minusDays(10))
                        .build()
        ));

        CreateReturnRequestDTO req = new CreateReturnRequestDTO();
        req.setOrderItemId(orderItem.getId());
        req.setReason("Too late");

        assertThrows(BadRequestException.class,
                () -> returnService.createReturnRequest("ankur@example.com", req));
    }

    @Test
    @DisplayName("updateReturnStatus triggers Shiprocket reverse pickup on APPROVED and Pine Labs refund on REFUNDED")
    void updateReturnStatus_approvedAndRefunded_triggersReversePickupAndRefund() {
        UUID returnId = UUID.randomUUID();
        ReturnRequest reqEntity = ReturnRequest.builder()
                .id(returnId)
                .orderItem(orderItem)
                .reason("Defective speaker")
                .status(ReturnStatus.REQUESTED)
                .refundAmount(BigDecimal.valueOf(74999))
                .build();

        Payment payment = Payment.builder()
                .id(UUID.randomUUID())
                .order(order)
                .method(PaymentMethod.ONLINE)
                .amount(BigDecimal.valueOf(74999))
                .status(PaymentStatus.SUCCESS)
                .pgTransactionId("v1-orig-order")
                .build();

        when(returnRequestRepository.findById(returnId)).thenReturn(Optional.of(reqEntity));
        when(returnRequestRepository.save(any(ReturnRequest.class))).thenAnswer(inv -> inv.getArgument(0));
        when(productVariantRepository.findForUpdateById(variant.getId())).thenReturn(Optional.of(variant));
        when(paymentRepository.findByOrderId(order.getId())).thenReturn(Optional.of(payment));

        UpdateReturnStatusRequestDTO approveDto = new UpdateReturnStatusRequestDTO();
        approveDto.setStatus(ReturnStatus.APPROVED);
        returnService.updateReturnStatus(returnId, approveDto, "admin@manojmobiles.com");

        verify(shiprocketService).createReverseReturnOrder(reqEntity);
        verify(smsService).sendSms(eq("9876543210"), eq(SmsTemplate.RETURN_APPROVED),
                eq(returnId.toString()), eq("ORD-20261130-55555"));

        UpdateReturnStatusRequestDTO pickedDto = new UpdateReturnStatusRequestDTO();
        pickedDto.setStatus(ReturnStatus.PICKED);
        returnService.updateReturnStatus(returnId, pickedDto, "admin@manojmobiles.com");

        UpdateReturnStatusRequestDTO refundDto = new UpdateReturnStatusRequestDTO();
        refundDto.setStatus(ReturnStatus.REFUNDED);
        returnService.updateReturnStatus(returnId, refundDto, "admin@manojmobiles.com");

        assertEquals(4, variant.getStockQty());
        verify(pineLabsPaymentService).initiateRefund(
                eq(order), eq(payment), eq(BigDecimal.valueOf(74999)),
                eq(returnId.toString()), contains("Defective speaker"), eq(false));
    }
}
