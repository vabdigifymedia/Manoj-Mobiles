package com.api.manojmobiles.service;

import com.api.manojmobiles.dto.invoice.InvoiceResponseDTO;
import com.api.manojmobiles.entity.*;
import com.api.manojmobiles.entity.enums.OrderStatus;
import com.api.manojmobiles.entity.enums.PaymentMethod;
import com.api.manojmobiles.entity.enums.PaymentStatus;
import com.api.manojmobiles.exception.BadRequestException;
import com.api.manojmobiles.repository.InvoiceSequenceRepository;
import com.api.manojmobiles.repository.InvoiceSettingRepository;
import com.api.manojmobiles.repository.OrderRepository;
import com.api.manojmobiles.repository.PaymentRepository;
import com.api.manojmobiles.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InvoiceServiceTest {

    @Mock
    private InvoiceSettingRepository invoiceSettingRepository;

    @Mock
    private InvoiceSequenceRepository invoiceSequenceRepository;

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private InvoiceService invoiceService;

    private User customer;
    private Order order;
    private Payment paidPayment;
    private InvoiceSetting settings;

    @BeforeEach
    void setUp() {
        customer = User.builder()
                .id(UUID.randomUUID())
                .name("Rahul Sharma")
                .email("rahul@example.com")
                .phone("9876543210")
                .build();

        Address address = Address.builder()
                .id(UUID.randomUUID())
                .label("Home")
                .recipientName("Rahul Sharma")
                .phone("9876543210")
                .addressLine("Sector 18")
                .city("Noida")
                .state("Uttar Pradesh")
                .pincode("201301")
                .build();

        Product product = Product.builder().id(UUID.randomUUID()).name("iPhone 16").build();
        ProductVariant variant = ProductVariant.builder()
                .id(UUID.randomUUID())
                .product(product)
                .variantName("128GB Black")
                .sku("IPH16-128-BLK")
                .mrp(new BigDecimal("79900.00"))
                .sellingPrice(new BigDecimal("74900.00"))
                .gstPercent(new BigDecimal("18.00"))
                .build();

        OrderItem item = new OrderItem();
        item.setId(UUID.randomUUID());
        item.setVariant(variant);
        item.setQty(1);
        item.setPrice(new BigDecimal("74900.00"));
        item.setSubtotal(new BigDecimal("74900.00"));

        order = Order.builder()
                .id(UUID.randomUUID())
                .orderNumber("MM-20261201-0001")
                .user(customer)
                .address(address)
                .totalAmount(new BigDecimal("71900.00"))
                .discountAmount(new BigDecimal("3000.00"))
                .deliveryCharge(BigDecimal.ZERO)
                .gstAmount(new BigDecimal("11425.42"))
                .appliedBankCardId(UUID.randomUUID())
                .appliedCardName("HDFC Bank Credit Card")
                .orderStatus(OrderStatus.CONFIRMED)
                .placedAt(LocalDateTime.now())
                .orderItems(List.of(item))
                .build();

        paidPayment = Payment.builder()
                .id(UUID.randomUUID())
                .order(order)
                .method(PaymentMethod.ONLINE)
                .status(PaymentStatus.SUCCESS)
                .txnId("TXN-1")
                .pgTransactionId("PL-1")
                .paidAt(LocalDateTime.now())
                .build();

        settings = InvoiceSetting.builder()
                .id(1L)
                .legalBusinessName("Manoj Mobiles Pvt Ltd")
                .gstin("07AABCM1234F1Z5")
                .invoicePrefix("INV")
                .sellerState("Delhi")
                .storeAddress("Nehru Place, New Delhi")
                .pricesIncludeTax(true)
                .build();
    }

    @Test
    void computeIndianFinancialYear_handlesAprToMarBoundaries() {
        assertEquals("2627", invoiceService.computeIndianFinancialYear(LocalDate.of(2026, 4, 1)));
        assertEquals("2627", invoiceService.computeIndianFinancialYear(LocalDate.of(2026, 12, 1)));
        assertEquals("2627", invoiceService.computeIndianFinancialYear(LocalDate.of(2027, 3, 31)));
        assertEquals("2526", invoiceService.computeIndianFinancialYear(LocalDate.of(2026, 3, 31)));
        assertEquals("2728", invoiceService.computeIndianFinancialYear(LocalDate.of(2027, 4, 1)));
    }

    @Test
    void assignInvoiceIfMissing_allocatesFormattedSequentialNumberAndIsIdempotent() {
        String currentFy = invoiceService.computeIndianFinancialYear(LocalDate.now());
        InvoiceSequence sequence = InvoiceSequence.builder()
                .financialYear(currentFy)
                .lastSequence(7L)
                .build();

        when(orderRepository.findForUpdateById(order.getId())).thenReturn(Optional.of(order));
        when(invoiceSettingRepository.findById(1L)).thenReturn(Optional.of(settings));
        when(invoiceSequenceRepository.findForUpdateByFinancialYear(currentFy)).thenReturn(Optional.of(sequence));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        Order first = invoiceService.assignInvoiceIfMissing(order);
        assertEquals("INV-" + currentFy + "-0008", first.getInvoiceNumber());
        assertNotNull(first.getInvoiceDate());
        assertEquals(8L, sequence.getLastSequence());

        // Second invocation must be a no-op and must not increment sequence again
        Order second = invoiceService.assignInvoiceIfMissing(first);
        assertEquals("INV-" + currentFy + "-0008", second.getInvoiceNumber());
        assertEquals(8L, sequence.getLastSequence());
        verify(invoiceSequenceRepository, times(1)).save(sequence);
    }

    @Test
    void getInvoiceForAdmin_isNonMutatingWhenUnassignedAndComputesIgstForInterState() {
        when(orderRepository.findById(order.getId())).thenReturn(Optional.of(order));
        when(paymentRepository.findByOrderId(order.getId())).thenReturn(Optional.of(paidPayment));
        when(invoiceSettingRepository.findById(1L)).thenReturn(Optional.of(settings));

        InvoiceResponseDTO dto = invoiceService.getInvoiceForAdmin(order.getId());

        assertNull(dto.getInvoiceNumber());
        assertTrue(dto.isInterState());
        assertEquals("Uttar Pradesh", dto.getPlaceOfSupply());
        assertEquals(BigDecimal.ZERO.setScale(2), dto.getTotalCgst());
        assertEquals(BigDecimal.ZERO.setScale(2), dto.getTotalSgst());
        assertTrue(dto.getTotalIgst().compareTo(BigDecimal.ZERO) > 0);
        assertEquals("HDFC Bank Credit Card", dto.getAppliedCardName());
        assertEquals(new BigDecimal("71900.00"), dto.getAmountPaid());
        verifyNoInteractions(invoiceSequenceRepository);
    }

    @Test
    void getInvoiceForCustomer_rejectsUnpaidPendingOrder() {
        order.setOrderStatus(OrderStatus.PLACED);
        Payment pending = Payment.builder().order(order).status(PaymentStatus.PENDING).build();

        when(userRepository.findByEmail("rahul@example.com")).thenReturn(Optional.of(customer));
        when(orderRepository.findById(order.getId())).thenReturn(Optional.of(order));
        when(paymentRepository.findByOrderId(order.getId())).thenReturn(Optional.of(pending));

        assertThrows(BadRequestException.class,
                () -> invoiceService.getInvoiceForCustomer("rahul@example.com", order.getId()));
        verifyNoInteractions(invoiceSequenceRepository);
    }

    @Test
    void getInvoiceForAdmin_includesProtectionPlanTotalsMatchingOrderTotal() {
        UUID planId = UUID.randomUUID();
        OrderItem item = order.getOrderItems().get(0);
        item.setProtectionPlanId(planId);
        item.setProtectionPlanName("Extended Warranty Pro");
        item.setProtectionPlanProvider("Onsitego");
        item.setProtectionPlanTenure("2 Years");
        item.setProtectionPlanPrice(new BigDecimal("4490.00"));
        item.setProtectionPolicyNumber("ONS-12345");
        item.setProtectionActivationStatus(com.api.manojmobiles.entity.enums.ProtectionActivationStatus.ACTIVATED);
        // 74900 + 4490 - 3000 discount = 76390.00
        order.setTotalAmount(new BigDecimal("76390.00"));

        when(orderRepository.findById(order.getId())).thenReturn(Optional.of(order));
        when(paymentRepository.findByOrderId(order.getId())).thenReturn(Optional.of(paidPayment));
        when(invoiceSettingRepository.findById(1L)).thenReturn(Optional.of(settings));

        InvoiceResponseDTO dto = invoiceService.getInvoiceForAdmin(order.getId());

        assertEquals(new BigDecimal("74900.00"), dto.getDeviceSubtotal());
        assertEquals(new BigDecimal("4490.00"), dto.getProtectionPlansSubtotal());
        assertEquals(new BigDecimal("79390.00"), dto.getItemsSubtotal());
        assertEquals(new BigDecimal("76390.00"), dto.getAmountPaid());
        assertEquals("ONS-12345", dto.getItems().get(0).getProtectionPolicyNumber());
    }
}
