package com.api.manojmobiles.service;

import com.api.manojmobiles.dto.cart.CartItemResponseDTO;
import com.api.manojmobiles.dto.cart.CartResponseDTO;
import com.api.manojmobiles.dto.order.CancelOrderRequestDTO;
import com.api.manojmobiles.dto.order.OrderResponseDTO;
import com.api.manojmobiles.dto.order.PlaceOrderRequestDTO;
import com.api.manojmobiles.entity.*;
import com.api.manojmobiles.entity.enums.DeliveryType;
import com.api.manojmobiles.entity.enums.OrderStatus;
import com.api.manojmobiles.entity.enums.PaymentMethod;
import com.api.manojmobiles.entity.enums.PaymentStatus;
import com.api.manojmobiles.entity.enums.StockStatus;
import com.api.manojmobiles.exception.BadRequestException;
import com.api.manojmobiles.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class OrderServicePincodeTest {

    @Mock private OrderRepository orderRepository;
    @Mock private OrderItemRepository orderItemRepository;
    @Mock private PaymentRepository paymentRepository;
    @Mock private OrderStatusHistoryRepository statusHistoryRepository;
    @Mock private ProductVariantRepository productVariantRepository;
    @Mock private ServiceablePincodeRepository pincodeRepository;
    @Mock private InventoryLogRepository inventoryLogRepository;
    @Mock private AddressRepository addressRepository;
    @Mock private UserRepository userRepository;
    @Mock private CartService cartService;
    @Mock private CouponService couponService;
    @Mock private NotificationService notificationService;
    @Mock private com.api.manojmobiles.service.sms.SmsService smsService;
    @Mock private com.api.manojmobiles.service.whatsapp.WhatsAppService whatsAppService;
    @Mock private com.api.manojmobiles.service.shiprocket.ShiprocketService shiprocketService;
    @Mock private com.api.manojmobiles.config.ShiprocketProperties shiprocketProperties;
    @Mock private PineLabsPaymentService pineLabsPaymentService;
    @Mock private DeliveryPartnerRepository deliveryPartnerRepository;
    @Mock private GoogleMapsService googleMapsService;
    @Mock private DeliveryService deliveryService;
    @Mock private StoreSettingService storeSettingService;
    @Mock private DeliveryPartnerService deliveryPartnerService;
    @Mock private DeliveryAgentRepository deliveryAgentRepository;
    @Mock private ShipmentRepository shipmentRepository;
    @Mock private LiveLocationService liveLocationService;
    @Mock private BankCardService bankCardService;
    @Mock private ProtectionPlanService protectionPlanService;
    @InjectMocks
    private OrderService orderService;

    private User user;
    private Address address;
    private ProductVariant variant;
    private CartResponseDTO cartDTO;
    private PlaceOrderRequestDTO placeOrderRequest;

    @BeforeEach
    void setUp() {
        UUID userId = UUID.randomUUID();
        user = User.builder()
                .id(userId)
                .name("Ankur Buyer")
                .email("buyer@example.com")
                .phone("9876543210")
                .build();

        address = Address.builder()
                .id(UUID.randomUUID())
                .user(user)
                .label("Home")
                .recipientName("Rahul Receiver")
                .phone("9988776655")
                .landmark("Near Metro Gate 2")
                .addressLine("123 Street")
                .city("Mumbai")
                .state("Maharashtra")
                .pincode("400001") // Non-local pincode
                .isDefault(true)
                .build();

        Product product = new Product();
        product.setId(UUID.randomUUID());
        product.setName("Smartphone X");

        variant = new ProductVariant();
        variant.setId(UUID.randomUUID());
        variant.setSku("SKU-X-128");
        variant.setProduct(product);
        variant.setVariantName("Smartphone X (128GB)");
        variant.setStockQty(10);
        variant.setSellingPrice(BigDecimal.valueOf(15000));
        variant.setGstPercent(BigDecimal.valueOf(18));
        variant.setStockStatus(StockStatus.IN_STOCK);

        CartItemResponseDTO itemDTO = CartItemResponseDTO.builder()
                .id(UUID.randomUUID())
                .variantId(variant.getId())
                .qty(1)
                .isAvailable(true)
                .build();

        cartDTO = CartResponseDTO.builder()
                .id(UUID.randomUUID())
                .items(List.of(itemDTO))
                .build();

        placeOrderRequest = PlaceOrderRequestDTO.builder()
                .addressId(address.getId())
                .paymentMethod(PaymentMethod.ONLINE)
                .build();
    }

    @Test
    @DisplayName("Place order succeeds even if pincode is not in local DB and defaults to standard 5 days")
    void placeOrder_unknownPincode_succeedsWithDefaultDelivery() {
        when(userRepository.findByEmail("buyer@example.com")).thenReturn(Optional.of(user));
        when(cartService.getCart("buyer@example.com", null)).thenReturn(cartDTO);
        when(addressRepository.findById(address.getId())).thenReturn(Optional.of(address));
        when(deliveryService.isHyperlocalEligible("400001", null, null)).thenReturn(false);

        // Pincode NOT in local DB
        when(pincodeRepository.findByPincode("400001")).thenReturn(Optional.empty());

        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> {
            Order o = invocation.getArgument(0);
            if (o.getId() == null) o.setId(UUID.randomUUID());
            return o;
        });
        when(orderRepository.existsByOrderNumber(any())).thenReturn(false);
        when(productVariantRepository.findForUpdateById(variant.getId())).thenReturn(Optional.of(variant));
        when(orderItemRepository.save(any(OrderItem.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(pineLabsPaymentService.createPaymentOrder(any(Order.class), any(Payment.class), any()))
                .thenReturn("https://pay.pluralpay.in/checkout");

        OrderResponseDTO response = orderService.placeOrder("buyer@example.com", placeOrderRequest);

        assertNotNull(response);
        assertEquals(DeliveryType.STANDARD, response.getDeliveryType());
        assertEquals("https://pay.pluralpay.in/checkout", response.getPaymentUrl());
        assertNotNull(response.getExpectedDeliveryDate());
        // Default delivery is +5 days
        LocalDate expectedDeliveryDate = response.getExpectedDeliveryDate().toLocalDate();
        assertEquals(LocalDate.now().plusDays(5), expectedDeliveryDate);
    }

    @Test
    @DisplayName("Place order uses local DB estimatedDeliveryDays when pincode is serviceable locally")
    void placeOrder_serviceableLocalPincode_usesCustomDeliveryDays() {
        when(userRepository.findByEmail("buyer@example.com")).thenReturn(Optional.of(user));
        when(cartService.getCart("buyer@example.com", null)).thenReturn(cartDTO);
        when(addressRepository.findById(address.getId())).thenReturn(Optional.of(address));
        when(deliveryService.isHyperlocalEligible("400001", null, null)).thenReturn(false);

        City mockCity = City.builder()
                .id(UUID.randomUUID())
                .name("Mumbai")
                .state("Maharashtra")
                .isActive(true)
                .build();
        ServiceablePincode localPincode = ServiceablePincode.builder()
                .pincode("400001")
                .city(mockCity)
                .estimatedDeliveryDays(2)
                .isActive(true)
                .build();
        when(pincodeRepository.findByPincode("400001")).thenReturn(Optional.of(localPincode));

        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> {
            Order o = invocation.getArgument(0);
            if (o.getId() == null) o.setId(UUID.randomUUID());
            return o;
        });
        when(orderRepository.existsByOrderNumber(any())).thenReturn(false);
        when(productVariantRepository.findForUpdateById(variant.getId())).thenReturn(Optional.of(variant));
        when(orderItemRepository.save(any(OrderItem.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(pineLabsPaymentService.createPaymentOrder(any(Order.class), any(Payment.class), any()))
                .thenReturn("https://pay.pluralpay.in/checkout");

        OrderResponseDTO response = orderService.placeOrder("buyer@example.com", placeOrderRequest);

        assertNotNull(response);
        assertEquals(DeliveryType.STANDARD, response.getDeliveryType());
        assertNotNull(response.getExpectedDeliveryDate());
        LocalDate expectedDeliveryDate = response.getExpectedDeliveryDate().toLocalDate();
        assertEquals(LocalDate.now().plusDays(2), expectedDeliveryDate);
    }

    @Test
    @DisplayName("Place order rejects Cash on Delivery completely")
    void placeOrder_codRejected_throwsBadRequest() {
        when(userRepository.findByEmail("buyer@example.com")).thenReturn(Optional.of(user));
        when(cartService.getCart("buyer@example.com", null)).thenReturn(cartDTO);

        PlaceOrderRequestDTO codRequest = PlaceOrderRequestDTO.builder()
                .addressId(address.getId())
                .paymentMethod(PaymentMethod.COD)
                .build();

        assertThrows(BadRequestException.class,
                () -> orderService.placeOrder("buyer@example.com", codRequest));
    }

    @Test
    @DisplayName("Place order automatically routes to STANDARD even if client passes HYPERLOCAL while paused")
    void placeOrder_hyperlocalRequestedWhilePaused_defaultsToStandard() {
        when(userRepository.findByEmail("buyer@example.com")).thenReturn(Optional.of(user));
        when(cartService.getCart("buyer@example.com", null)).thenReturn(cartDTO);
        when(addressRepository.findById(address.getId())).thenReturn(Optional.of(address));
        when(deliveryService.isHyperlocalEligible("400001", null, null)).thenReturn(false);
        when(pincodeRepository.findByPincode("400001")).thenReturn(Optional.empty());
        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> {
            Order o = invocation.getArgument(0);
            if (o.getId() == null) o.setId(UUID.randomUUID());
            return o;
        });
        when(orderRepository.existsByOrderNumber(any())).thenReturn(false);
        when(productVariantRepository.findForUpdateById(variant.getId())).thenReturn(Optional.of(variant));
        when(orderItemRepository.save(any(OrderItem.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(pineLabsPaymentService.createPaymentOrder(any(Order.class), any(Payment.class), any()))
                .thenReturn("https://pay.pluralpay.in/checkout");

        PlaceOrderRequestDTO hyperRequest = PlaceOrderRequestDTO.builder()
                .addressId(address.getId())
                .deliveryType(DeliveryType.HYPERLOCAL)
                .build(); // paymentMethod omitted -> defaults to ONLINE

        OrderResponseDTO response = orderService.placeOrder("buyer@example.com", hyperRequest);

        assertNotNull(response);
        assertEquals(DeliveryType.STANDARD, response.getDeliveryType());
        assertEquals(PaymentMethod.ONLINE, response.getPaymentMethod());
    }

    @Test
    @DisplayName("User cancel restocks inventory and triggers Pine Labs refund for paid orders")
    void cancelOrder_paidOrder_restocksAndInitiatesRefund() {
        UUID orderId = UUID.randomUUID();
        variant.setStockQty(4);
        variant.setStockStatus(StockStatus.LIMITED_STOCK);

        OrderItem orderItem = OrderItem.builder()
                .id(UUID.randomUUID())
                .variant(variant)
                .qty(2)
                .price(BigDecimal.valueOf(15000))
                .subtotal(BigDecimal.valueOf(30000))
                .build();

        Order order = Order.builder()
                .id(orderId)
                .orderNumber("ORD-20261130-99001")
                .user(user)
                .address(address)
                .orderStatus(OrderStatus.CONFIRMED)
                .deliveryType(DeliveryType.STANDARD)
                .totalAmount(BigDecimal.valueOf(30000))
                .orderItems(List.of(orderItem))
                .build();

        Payment payment = Payment.builder()
                .id(UUID.randomUUID())
                .order(order)
                .method(PaymentMethod.ONLINE)
                .amount(BigDecimal.valueOf(30000))
                .status(PaymentStatus.SUCCESS)
                .pgTransactionId("v1-paid-123")
                .paymentMode("UPI")
                .build();

        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        when(userRepository.findByEmail("buyer@example.com")).thenReturn(Optional.of(user));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));
        when(productVariantRepository.findForUpdateById(variant.getId())).thenReturn(Optional.of(variant));
        when(paymentRepository.findByOrderId(orderId)).thenReturn(Optional.of(payment));

        CancelOrderRequestDTO cancelReq = new CancelOrderRequestDTO();
        cancelReq.setReason("Changed mind");

        OrderResponseDTO result = orderService.cancelOrder("buyer@example.com", orderId, cancelReq);

        assertEquals(OrderStatus.CANCELLED, result.getOrderStatus());
        assertEquals("Ankur Buyer", result.getCustomerName());
        assertEquals("buyer@example.com", result.getCustomerEmail());
        assertEquals("9876543210", result.getCustomerPhone());
        assertEquals("Rahul Receiver", result.getAddress().getRecipientName());
        assertEquals("9988776655", result.getAddress().getPhone());
        assertEquals("Near Metro Gate 2", result.getAddress().getLandmark());
        assertEquals("v1-paid-123", result.getPgTransactionId());
        assertEquals("UPI", result.getPaymentMode());
        assertEquals("SKU-X-128", result.getOrderItems().get(0).getSku());
        assertEquals(6, variant.getStockQty());
        assertEquals(StockStatus.IN_STOCK, variant.getStockStatus());
        verify(pineLabsPaymentService).initiateRefund(
                eq(order), eq(payment), isNull(), eq(orderId.toString()), eq("Changed mind"), eq(false));
        verify(shiprocketService).cancelOrderIfSynced(order);
    }

    @Test
    @DisplayName("Admin cancel via updateOrderStatus restocks inventory and triggers Pine Labs refund")
    void updateOrderStatus_adminCancelPaidOrder_restocksAndInitiatesRefund() {
        UUID orderId = UUID.randomUUID();
        variant.setStockQty(0);
        variant.setStockStatus(StockStatus.OUT_OF_STOCK);

        OrderItem orderItem = OrderItem.builder()
                .id(UUID.randomUUID())
                .variant(variant)
                .qty(1)
                .price(BigDecimal.valueOf(15000))
                .subtotal(BigDecimal.valueOf(15000))
                .build();

        Order order = Order.builder()
                .id(orderId)
                .orderNumber("ORD-20261130-99002")
                .user(user)
                .address(address)
                .orderStatus(OrderStatus.CONFIRMED)
                .deliveryType(DeliveryType.STANDARD)
                .totalAmount(BigDecimal.valueOf(15000))
                .orderItems(List.of(orderItem))
                .build();

        Payment payment = Payment.builder()
                .id(UUID.randomUUID())
                .order(order)
                .method(PaymentMethod.ONLINE)
                .amount(BigDecimal.valueOf(15000))
                .status(PaymentStatus.SUCCESS)
                .pgTransactionId("v1-paid-456")
                .build();

        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));
        when(productVariantRepository.findForUpdateById(variant.getId())).thenReturn(Optional.of(variant));
        when(paymentRepository.findByOrderId(orderId)).thenReturn(Optional.of(payment));

        OrderResponseDTO result = orderService.updateOrderStatus(orderId, OrderStatus.CANCELLED, "Out of stock", "admin@manojmobiles.com");

        assertEquals(OrderStatus.CANCELLED, result.getOrderStatus());
        assertEquals(1, variant.getStockQty());
        assertEquals(StockStatus.LIMITED_STOCK, variant.getStockStatus());
        verify(pineLabsPaymentService).initiateRefund(
                eq(order), eq(payment), isNull(), eq(orderId.toString()), eq("Out of stock"), eq(false));
        verify(shiprocketService).cancelOrderIfSynced(order);
    }

    @Test
    @DisplayName("retryOrderPayment re-reserves stock for PAYMENT_FAILED order and issues fresh Pine Labs checkout URL")
    void retryOrderPayment_paymentFailedOrder_reReservesStockAndRetries() {
        UUID orderId = UUID.randomUUID();
        variant.setStockQty(5);
        variant.setStockStatus(StockStatus.LIMITED_STOCK);

        OrderItem orderItem = OrderItem.builder()
                .id(UUID.randomUUID())
                .variant(variant)
                .qty(2)
                .price(BigDecimal.valueOf(15000))
                .subtotal(BigDecimal.valueOf(30000))
                .build();

        Order order = Order.builder()
                .id(orderId)
                .orderNumber("ORD-20261201-77701")
                .user(user)
                .address(address)
                .orderStatus(OrderStatus.PAYMENT_FAILED)
                .deliveryType(DeliveryType.STANDARD)
                .totalAmount(BigDecimal.valueOf(30000))
                .orderItems(List.of(orderItem))
                .build();

        Payment payment = Payment.builder()
                .id(UUID.randomUUID())
                .order(order)
                .method(PaymentMethod.ONLINE)
                .amount(BigDecimal.valueOf(30000))
                .status(PaymentStatus.FAILED)
                .pgTransactionId("v1-old-failed")
                .attemptCount(1)
                .build();

        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        when(userRepository.findByEmailIgnoreCase("buyer@example.com")).thenReturn(Optional.of(user));
        when(paymentRepository.findByOrderId(orderId)).thenReturn(Optional.of(payment));
        when(productVariantRepository.findForUpdateById(variant.getId())).thenReturn(Optional.of(variant));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));
        when(pineLabsPaymentService.createPaymentOrder(eq(order), eq(payment), eq("https://emistore.in/cb")))
                .thenReturn("https://api.pluralpay.in/checkout/v2");

        OrderResponseDTO result = orderService.retryOrderPayment("buyer@example.com", orderId, "https://emistore.in/cb");

        assertEquals(OrderStatus.PLACED, result.getOrderStatus());
        assertEquals(3, variant.getStockQty());
        assertEquals("https://api.pluralpay.in/checkout/v2", result.getPaymentUrl());
        verify(pineLabsPaymentService).createPaymentOrder(order, payment, "https://emistore.in/cb");
    }

    @Test
    @DisplayName("retryOrderPayment syncs pending transaction first and refuses duplicate charge if already paid")
    void retryOrderPayment_alreadyPaidOnGateway_throwsBadRequest() {
        UUID orderId = UUID.randomUUID();
        Order order = Order.builder()
                .id(orderId)
                .orderNumber("ORD-20261201-77702")
                .user(user)
                .address(address)
                .orderStatus(OrderStatus.PLACED)
                .deliveryType(DeliveryType.STANDARD)
                .totalAmount(BigDecimal.valueOf(15000))
                .build();

        Payment payment = Payment.builder()
                .id(UUID.randomUUID())
                .order(order)
                .method(PaymentMethod.ONLINE)
                .amount(BigDecimal.valueOf(15000))
                .status(PaymentStatus.PENDING)
                .pgTransactionId("v1-active-paid")
                .build();

        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        when(userRepository.findByEmailIgnoreCase("buyer@example.com")).thenReturn(Optional.of(user));
        when(paymentRepository.findByOrderId(orderId)).thenReturn(Optional.of(payment));
        doAnswer(inv -> {
            payment.setStatus(PaymentStatus.SUCCESS);
            order.setOrderStatus(OrderStatus.CONFIRMED);
            return null;
        }).when(pineLabsPaymentService).syncPaymentStatusForOrder(order, payment);

        assertThrows(BadRequestException.class,
                () -> orderService.retryOrderPayment("buyer@example.com", orderId, "https://emistore.in/cb"));
        verify(pineLabsPaymentService, never()).createPaymentOrder(any(), any(), any());
    }
}
