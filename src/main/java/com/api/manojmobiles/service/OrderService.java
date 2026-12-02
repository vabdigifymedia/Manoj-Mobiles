package com.api.manojmobiles.service;

import com.api.manojmobiles.config.ShiprocketProperties;
import com.api.manojmobiles.dto.address.AddressResponseDTO;
import com.api.manojmobiles.dto.cart.CartItemResponseDTO;
import com.api.manojmobiles.dto.cart.CartResponseDTO;
import com.api.manojmobiles.dto.order.OrderItemResponseDTO;
import com.api.manojmobiles.dto.order.OrderResponseDTO;
import com.api.manojmobiles.dto.order.PlaceOrderRequestDTO;
import com.api.manojmobiles.dto.protection.UpdateOrderItemProtectionStatusRequestDTO;
import com.api.manojmobiles.entity.*;
import com.api.manojmobiles.entity.enums.OrderStatus;
import com.api.manojmobiles.entity.enums.PaymentMethod;
import com.api.manojmobiles.entity.enums.PaymentStatus;
import com.api.manojmobiles.entity.enums.ProtectionActivationStatus;
import com.api.manojmobiles.entity.enums.NotificationType;
import com.api.manojmobiles.exception.BadRequestException;
import com.api.manojmobiles.exception.ResourceNotFoundException;
import com.api.manojmobiles.repository.*;
import com.api.manojmobiles.service.sms.SmsService;
import com.api.manojmobiles.service.sms.SmsTemplate;
import com.api.manojmobiles.service.shiprocket.ShiprocketService;
import com.api.manojmobiles.service.whatsapp.WhatsAppService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrderService {

        private final OrderRepository orderRepository;
        private final OrderItemRepository orderItemRepository;
        private final PaymentRepository paymentRepository;
        private final OrderStatusHistoryRepository statusHistoryRepository;
        private final ProductVariantRepository productVariantRepository;
        private final ServiceablePincodeRepository pincodeRepository;
        private final InventoryLogRepository inventoryLogRepository;
        private final AddressRepository addressRepository;
        private final UserRepository userRepository;
        private final CartService cartService;
        private final CouponService couponService;
        private final NotificationService notificationService;
        private final SmsService smsService;
        private final WhatsAppService whatsAppService;
        private final ShiprocketService shiprocketService;
        private final ShiprocketProperties shiprocketProperties;
        private final PineLabsPaymentService pineLabsPaymentService;
        private final DeliveryPartnerRepository deliveryPartnerRepository;
        private final GoogleMapsService googleMapsService;
        private final DeliveryService deliveryService;
        private final StoreSettingService storeSettingService;
        private final DeliveryPartnerService deliveryPartnerService;
        private final DeliveryAgentRepository deliveryAgentRepository;
        private final ShipmentRepository shipmentRepository;
        private final LiveLocationService liveLocationService;
        private final BankCardService bankCardService;
        private final ProtectionPlanService protectionPlanService;

        @Value("${app.payment.mock-enabled:false}")
        private boolean mockPaymentEnabled;

        @Transactional
        public OrderResponseDTO placeOrder(String username, PlaceOrderRequestDTO request) {
                User user = userRepository.findByEmail(username)
                                .orElseGet(() -> userRepository.findByPhone(username)
                                                .orElseThrow(() -> new ResourceNotFoundException("User not found")));

                // 1. Fetch Cart
                CartResponseDTO cartDTO = cartService.getCart(username, null);
                if (cartDTO.getItems() == null || cartDTO.getItems().isEmpty()) {
                        throw new BadRequestException("Cart is empty");
                }

                // Check if there are any unavailable items
                for (CartItemResponseDTO item : cartDTO.getItems()) {
                        if (!item.getIsAvailable()) {
                                throw new BadRequestException("Remove unavailable items from cart before checkout");
                        }
                }

                // Disallow Cash on Delivery; default omitted method to ONLINE
                if (request.getPaymentMethod() == PaymentMethod.COD) {
                        throw new BadRequestException("Cash on Delivery (COD) is not available. Please choose an online payment method.");
                }
                PaymentMethod resolvedPaymentMethod = request.getPaymentMethod() != null
                                ? request.getPaymentMethod()
                                : PaymentMethod.ONLINE;

                // 2. Validate Address
                Address address = addressRepository.findById(request.getAddressId())
                                .orElseThrow(() -> new ResourceNotFoundException("Address not found"));
                if (!address.getUser().getId().equals(user.getId())) {
                        throw new BadRequestException("Address does not belong to user");
                }

                // 3. Expected Delivery Calculation & Delivery Type
                // Customer does not need to choose delivery type; all orders default automatically to STANDARD delivery.
                Optional<ServiceablePincode> localPincode = pincodeRepository.findByPincode(address.getPincode());
                boolean hyperlocalEligible = deliveryService.isHyperlocalEligible(
                                address.getPincode(), address.getLat(), address.getLng());

                com.api.manojmobiles.entity.enums.DeliveryType deliveryType;
                if (hyperlocalEligible && request.getDeliveryType() == com.api.manojmobiles.entity.enums.DeliveryType.HYPERLOCAL) {
                        deliveryType = com.api.manojmobiles.entity.enums.DeliveryType.HYPERLOCAL;
                } else {
                        deliveryType = com.api.manojmobiles.entity.enums.DeliveryType.STANDARD;
                }

                StoreSetting storeSettings = storeSettingService.getCurrentSettings();
                LocalDateTime expectedDelivery;
                if (deliveryType == com.api.manojmobiles.entity.enums.DeliveryType.HYPERLOCAL) {
                        expectedDelivery = googleMapsService.calculateETA(
                                        deliveryService.resolveStoreLat(storeSettings),
                                        deliveryService.resolveStoreLng(storeSettings),
                                        address.getLat(),
                                        address.getLng());
                } else {
                        int defaultDays = (deliveryService != null && deliveryService.resolveStandardEstimatedDays(storeSettings) > 0)
                                        ? deliveryService.resolveStandardEstimatedDays(storeSettings)
                                        : 5;
                        int standardDays = localPincode.isPresent()
                                        && localPincode.get().getEstimatedDeliveryDays() != null
                                        && localPincode.get().getEstimatedDeliveryDays() > 0
                                                        ? localPincode.get().getEstimatedDeliveryDays()
                                                        : defaultDays;
                        expectedDelivery = LocalDateTime.now().plusDays(standardDays);
                }

                Double orderLat = address.getLat() != null ? address.getLat() : address.getLatitude();
                Double orderLng = address.getLng() != null ? address.getLng() : address.getLongitude();

                // 4. Create Order Object
                Order order = Order.builder()
                                .user(user)
                                .address(address)
                                .orderStatus(OrderStatus.PLACED)
                                .placedAt(LocalDateTime.now())
                                .updatedAt(LocalDateTime.now())
                                .deliveryType(deliveryType)
                                .expectedDeliveryDate(expectedDelivery)
                                .shippingLat(orderLat)
                                .shippingLng(orderLng)
                                .deliveryCharge(BigDecimal.ZERO) // Free Delivery Rule
                                .discountAmount(BigDecimal.ZERO) // Coupon out of scope
                                .totalAmount(BigDecimal.ZERO)
                                .gstAmount(BigDecimal.ZERO)
                                .build();
                order.setDestinationLat(orderLat);
                order.setDestinationLng(orderLng);

                // 5. Generate Order Number
                order.setOrderNumber(generateOrderNumber());

                order = orderRepository.save(order);

                // 6. Calculate Totals and Deduct Stock safely
                BigDecimal subTotal = BigDecimal.ZERO;
                BigDecimal protectionTotal = BigDecimal.ZERO;
                BigDecimal gstTotal = BigDecimal.ZERO;
                List<OrderItem> orderItems = new ArrayList<>();
                Map<UUID, BigDecimal> productSubtotals = new LinkedHashMap<>();

                for (CartItemResponseDTO itemDTO : cartDTO.getItems()) {
                        // Pessimistic Lock & Deduct Stock
                        ProductVariant variant = deductVariantStock(itemDTO.getVariantId(), itemDTO.getQty());

                        // Calculations (device selling price only inside subTotal & productSubtotals)
                        BigDecimal itemPrice = variant.getSellingPrice();
                        BigDecimal itemSubTotal = itemPrice.multiply(BigDecimal.valueOf(itemDTO.getQty()));
                        if (variant.getProduct() != null) {
                                productSubtotals.merge(variant.getProduct().getId(), itemSubTotal, BigDecimal::add);
                        }

                        BigDecimal gstPercent = variant.getGstPercent() != null
                                        ? new BigDecimal(variant.getGstPercent().toString())
                                        : BigDecimal.ZERO;
                        BigDecimal gstAmount = itemSubTotal.multiply(gstPercent).divide(BigDecimal.valueOf(100), 2,
                                        RoundingMode.HALF_UP);

                        subTotal = subTotal.add(itemSubTotal);
                        gstTotal = gstTotal.add(gstAmount);

                        // Create OrderItem + server-side protection plan snapshot if attached
                        OrderItem orderItem = new OrderItem();
                        orderItem.setOrder(order);
                        orderItem.setVariant(variant);
                        orderItem.setQty(itemDTO.getQty());
                        orderItem.setPrice(itemPrice);
                        orderItem.setSubtotal(itemSubTotal);

                        if (itemDTO.getProtectionPlanId() != null) {
                                UUID productId = variant.getProduct() != null ? variant.getProduct().getId() : null;
                                ProtectionPlanService.ResolvedProtectionPlan resolvedPlan = protectionPlanService
                                                .resolveProtectionPlanForVariant(
                                                                productId,
                                                                variant.getId(),
                                                                itemDTO.getProtectionPlanId(),
                                                                itemPrice);
                                if (resolvedPlan != null) {
                                        orderItem.setProtectionPlanId(resolvedPlan.protectionPlanId());
                                        orderItem.setProtectionPlanName(resolvedPlan.protectionPlanName());
                                        orderItem.setProtectionPlanProvider(resolvedPlan.protectionPlanProvider());
                                        orderItem.setProtectionPlanTenure(resolvedPlan.protectionPlanTenure());
                                        orderItem.setProtectionPlanPrice(resolvedPlan.protectionPlanPrice());
                                        orderItem.setProtectionActivationStatus(ProtectionActivationStatus.PENDING_ACTIVATION);
                                        protectionTotal = protectionTotal.add(
                                                        resolvedPlan.protectionPlanPrice()
                                                                        .multiply(BigDecimal.valueOf(itemDTO.getQty())));
                                }
                        } else {
                                orderItem.setProtectionActivationStatus(ProtectionActivationStatus.NONE);
                        }

                        orderItems.add(orderItemRepository.save(orderItem));
                }

                BigDecimal discountAmount = BigDecimal.ZERO;
                Coupon appliedCoupon = null;

                if (request.getCouponCode() != null && !request.getCouponCode().trim().isEmpty()) {
                        appliedCoupon = couponService.getCouponEntityByCode(request.getCouponCode().trim());
                        discountAmount = couponService.validateAndCalculateDiscount(appliedCoupon, subTotal, user);
                }

                if (request.getBankCardId() != null) {
                        BankCardService.AppliedCardDiscountResult cardResult = bankCardService.applyBankCardDiscount(
                                        request.getBankCardId(), request.getCardBin(), productSubtotals, subTotal);
                        order.setAppliedBankCardId(cardResult.bankCardId());
                        order.setAppliedCardName(cardResult.cardName());
                        order.setAppliedCardType(cardResult.cardType());
                        order.setAppliedCardImageUrl(cardResult.cardImageUrl());
                        discountAmount = discountAmount.add(cardResult.discountAmount()).min(subTotal);
                }

                BigDecimal deliveryCharge = deliveryService.computeDeliveryCharge(deliveryType, subTotal);
                BigDecimal effectiveDeliveryCharge = deliveryCharge != null ? deliveryCharge : BigDecimal.ZERO;
                order.setDeliveryCharge(effectiveDeliveryCharge);
                order.setDiscountAmount(discountAmount);
                order.setTotalAmount(subTotal.subtract(discountAmount).max(BigDecimal.ZERO)
                                .add(protectionTotal)
                                .add(effectiveDeliveryCharge));
                order.setGstAmount(gstTotal);
                orderRepository.save(order);

                if (appliedCoupon != null) {
                        couponService.recordCouponUsage(appliedCoupon, user, order);
                }

                // 7. Create Payment
                Payment payment = Payment.builder()
                                .order(order)
                                .method(resolvedPaymentMethod)
                                .amount(order.getTotalAmount())
                                .status(PaymentStatus.PENDING)
                                .build();
                paymentRepository.save(payment);

                // 8. Order Status History
                OrderStatusHistory history = OrderStatusHistory.builder()
                                .order(order)
                                .status(OrderStatus.PLACED)
                                .changedAt(LocalDateTime.now())
                                .note("Order created; awaiting online payment")
                                .build();
                statusHistoryRepository.save(history);

                // 9. Clear Cart finally
                cartService.clearCart(cartDTO.getId());

                // 10. In-app notification (SMS/WhatsApp order confirmation is sent once Pine Labs payment succeeds)
                notificationService.createNotification(
                                user,
                                "Order Initiated",
                                "Order " + order.getOrderNumber() + " created. Complete online payment to confirm.",
                                NotificationType.ORDER_UPDATE);

                log.info("Order {} placed for user {} (awaiting payment)", order.getOrderNumber(), username);

                // 11. Generate Pine Labs Payment Link (all orders are online-paid now)
                String paymentUrl = pineLabsPaymentService.createPaymentOrder(order, payment, request.getReturnUrl());

                OrderResponseDTO responseDTO = mapToDTO(order, orderItems, payment);
                responseDTO.setPaymentUrl(paymentUrl);
                return responseDTO;
        }

        @Transactional
        public OrderResponseDTO assignDeliveryPartner(UUID orderId,
                        com.api.manojmobiles.dto.order.AssignDeliveryPartnerRequestDTO request) {
                Order order = orderRepository.findById(orderId)
                                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));

                if (order.getDeliveryType() != com.api.manojmobiles.entity.enums.DeliveryType.HYPERLOCAL) {
                        throw new BadRequestException("Only hyperlocal orders can be assigned a delivery partner");
                }

                DeliveryPartner partner = deliveryPartnerRepository.findById(request.getDeliveryPartnerId())
                                .orElseThrow(() -> new ResourceNotFoundException("Delivery Partner not found"));

                order.setDeliveryPartner(partner);

                // Calculate ETA & Route
                StoreSetting storeSettings = storeSettingService.getCurrentSettings();
                Double storeLat = deliveryService.resolveStoreLat(storeSettings);
                Double storeLng = deliveryService.resolveStoreLng(storeSettings);
                com.api.manojmobiles.dto.delivery.RouteInfoDTO route = googleMapsService.getRoute(
                                storeLat, storeLng, order.getShippingLat(), order.getShippingLng());
                LocalDateTime eta = route.getEta();
                LocalDateTime now = LocalDateTime.now();
                order.setExpectedDeliveryDate(eta);
                order.setOrderStatus(OrderStatus.OUT_FOR_DELIVERY);
                order.setUpdatedAt(now);

                order = orderRepository.save(order);
                final Order currentOrder = order;

                // Auto-sync underlying DeliveryAgent and Shipment so real-time GPS tracking works
                DeliveryAgent agent = deliveryPartnerService.getOrCreateAgentForPartner(partner);
                Shipment shipment = shipmentRepository.findByOrderId(currentOrder.getId())
                                .orElseGet(() -> Shipment.builder().order(currentOrder).build());
                shipment.setAgent(agent);
                shipment.setAssignedAt(now);
                shipment.setPickedAt(now);
                shipment.setCurrentStatus(OrderStatus.OUT_FOR_DELIVERY);
                shipment.setRoutePolyline(route.getEncodedPolyline());
                shipment.setRouteDistanceMetres(route.getDistanceMetres());
                shipment.setRouteDurationSeconds(route.getDurationSeconds());
                shipment.setStoreLat(storeLat);
                shipment.setStoreLng(storeLng);
                shipment.setProgress(0.0);
                shipment.setRemainingMetres(route.getDistanceMetres());
                shipment.setRemainingSeconds(route.getDurationSeconds());
                shipment.setEta(eta);
                shipment.setLastLat(storeLat);
                shipment.setLastLng(storeLng);
                shipment.setLastLocationAt(now);
                shipmentRepository.save(shipment);

                liveLocationService.updateLiveLocation(order.getId(), storeLat, storeLng);

                if (agent != null) {
                        agent.setIsAvailable(false);
                        deliveryAgentRepository.save(agent);
                }

                deliveryService.broadcastTrackingEvent(order,
                                com.api.manojmobiles.dto.delivery.TrackingEventDTO.builder()
                                                .eventType(com.api.manojmobiles.dto.delivery.TrackingEventType.AGENT_ASSIGNED)
                                                .orderId(order.getId())
                                                .orderNumber(order.getOrderNumber())
                                                .status(OrderStatus.OUT_FOR_DELIVERY)
                                                .lat(storeLat)
                                                .lng(storeLng)
                                                .progress(0.0)
                                                .remainingMetres(route.getDistanceMetres())
                                                .remainingSeconds(route.getDurationSeconds())
                                                .eta(eta)
                                                .routePolyline(route.getEncodedPolyline())
                                                .routeDistanceMetres(route.getDistanceMetres())
                                                .routeDurationSeconds(route.getDurationSeconds())
                                                .agent(com.api.manojmobiles.dto.delivery.DeliveryAgentResponseDTO.builder()
                                                                .id(partner.getId())
                                                                .name(partner.getName())
                                                                .phone(partner.getPhone())
                                                                .vehicleNo(partner.getVehicleNo())
                                                                .isAvailable(partner.getIsActive())
                                                                .build())
                                                .message(partner.getName() + " is out for delivery with your order")
                                                .timestamp(LocalDateTime.now())
                                                .build());

                // Send Notification
                notificationService.createNotification(
                                order.getUser(),
                                "Out for Delivery",
                                "Your order is out for delivery. Expected time: "
                                                + eta.format(DateTimeFormatter.ofPattern("hh:mm a")),
                                NotificationType.ORDER_UPDATE);

                if (order.getUser().getPhone() != null) {
                        smsService.sendSms(order.getUser().getPhone(), SmsTemplate.OUT_FOR_DELIVERY,
                                        order.getOrderNumber(), partner.getName(), 
                                        eta.format(DateTimeFormatter.ofPattern("hh:mm a")), 
                                        "manojmobiles.com");
                }

                // WhatsApp: Out for Delivery with live tracking link
                if (whatsAppService != null && order.getUser().getPhone() != null) {
                        String trackingUrl = "https://emistore.in/orders/" + order.getId() + "/tracking";
                        whatsAppService.sendOutForDelivery(order.getUser().getPhone(), order.getUser().getName(),
                                        order.getOrderNumber(), partner.getName(),
                                        eta.format(DateTimeFormatter.ofPattern("hh:mm a")), trackingUrl);
                }

                return mapToDTO(order, order.getOrderItems(),
                                paymentRepository.findByOrderId(order.getId()).orElse(null));
        }

        @Transactional
        public OrderResponseDTO cancelOrder(String username, UUID orderId,
                        com.api.manojmobiles.dto.order.CancelOrderRequestDTO request) {
                Order order = orderRepository.findById(orderId)
                                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));

                User user = userRepository.findByEmail(username)
                                .orElseGet(() -> userRepository.findByPhone(username)
                                                .orElseThrow(() -> new ResourceNotFoundException("User not found")));

                if (!order.getUser().getId().equals(user.getId())) {
                        throw new org.springframework.security.access.AccessDeniedException(
                                        "You do not have access to this order");
                }

                if (order.getOrderStatus() != OrderStatus.PLACED && order.getOrderStatus() != OrderStatus.CONFIRMED) {
                        throw new BadRequestException("Order cannot be cancelled at this stage. Current status: "
                                        + order.getOrderStatus());
                }

                order.setOrderStatus(OrderStatus.CANCELLED);
                order.setUpdatedAt(LocalDateTime.now());
                order = orderRepository.save(order);

                restockOrderItems(order);

                Payment payment = paymentRepository.findByOrderId(orderId).orElse(null);
                boolean refundablePayment = processCancellationRefundAndSync(
                                order, payment, request != null ? request.getReason() : "Cancelled by user");

                OrderStatusHistory history = OrderStatusHistory.builder()
                                .order(order)
                                .status(OrderStatus.CANCELLED)
                                .changedAt(LocalDateTime.now())
                                .note("Cancelled by user. Reason: " + (request != null ? request.getReason() : ""))
                                .updatedBy(username)
                                .build();
                statusHistoryRepository.save(history);

                log.info("Order {} cancelled by user {}", order.getOrderNumber(), username);

                // Send Notification
                notificationService.createNotification(
                                user,
                                "Order Cancelled",
                                "Your order " + order.getOrderNumber() + " has been cancelled.",
                                NotificationType.ORDER_UPDATE);

                if (user.getPhone() != null) {
                        String refundAmount = refundablePayment ? order.getTotalAmount().toString() : "0";
                        smsService.sendSms(user.getPhone(), SmsTemplate.ORDER_CANCELLED,
                                        order.getOrderNumber(), refundAmount);

                        // WhatsApp: Order Cancelled
                        if (whatsAppService != null) {
                                whatsAppService.sendOrderCancelled(user.getPhone(), user.getName(),
                                                order.getOrderNumber(), refundAmount);
                        }
                }

                return mapToDTO(order, order.getOrderItems(), payment);
        }

        @Transactional
        public OrderResponseDTO mockPayment(UUID orderId) {
                if (!mockPaymentEnabled) {
                        throw new BadRequestException("Mock payment is disabled in production");
                }
                Order order = orderRepository.findById(orderId)
                                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));

                Payment payment = paymentRepository.findByOrderId(orderId)
                                .orElseThrow(() -> new ResourceNotFoundException("Payment not found for order"));

                if (payment.getMethod() == PaymentMethod.COD) {
                        throw new BadRequestException("Mock payment is not applicable for COD orders");
                }

                if (payment.getStatus() == PaymentStatus.SUCCESS) {
                        throw new BadRequestException("Payment is already successful");
                }

                payment.setStatus(PaymentStatus.SUCCESS);
                payment.setPaidAt(LocalDateTime.now());
                payment.setTxnId("MOCK-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
                paymentRepository.save(payment);

                order.setOrderStatus(OrderStatus.CONFIRMED);
                order.setUpdatedAt(LocalDateTime.now());
                orderRepository.save(order);

                OrderStatusHistory history = OrderStatusHistory.builder()
                                .order(order)
                                .status(OrderStatus.CONFIRMED)
                                .changedAt(LocalDateTime.now())
                                .note("Payment successful via mock endpoint")
                                .build();
                statusHistoryRepository.save(history);

                deliveryService.broadcastTrackingEvent(order,
                                com.api.manojmobiles.dto.delivery.TrackingEventDTO.builder()
                                                .eventType(com.api.manojmobiles.dto.delivery.TrackingEventType.STATUS_CHANGE)
                                                .orderId(order.getId())
                                                .orderNumber(order.getOrderNumber())
                                                .status(OrderStatus.CONFIRMED)
                                                .eta(order.getExpectedDeliveryDate())
                                                .message("Payment confirmed! Preparing your order.")
                                                .timestamp(LocalDateTime.now())
                                                .build());

                // Send Notification
                notificationService.createNotification(
                                order.getUser(),
                                "Payment Successful",
                                "Payment for order " + order.getOrderNumber()
                                                + " was successful. Your order is confirmed.",
                                NotificationType.ORDER_UPDATE);

                if (order.getUser().getPhone() != null) {
                        smsService.sendSms(order.getUser().getPhone(), SmsTemplate.ORDER_CONFIRMED, 
                                        payment.getAmount().toString(), order.getOrderNumber());

                        // WhatsApp: Order Confirmed
                        if (whatsAppService != null) {
                                whatsAppService.sendOrderConfirmed(order.getUser().getPhone(), order.getUser().getName(),
                                                order.getOrderNumber(), payment.getAmount().toString());
                        }
                }

                tryAutoDispatchShiprocket(order);

                return mapToDTO(order, order.getOrderItems(), payment);
        }

        @Transactional
        public OrderResponseDTO verifyOrderPayment(String username, UUID orderId) {
                Order order = orderRepository.findById(orderId)
                                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));

                User user = userRepository.findByEmailIgnoreCase(username)
                                .orElseGet(() -> userRepository.findByPhone(username)
                                                .orElseThrow(() -> new ResourceNotFoundException("User not found")));

                if (!order.getUser().getId().equals(user.getId())) {
                        throw new org.springframework.security.access.AccessDeniedException(
                                        "You do not have access to this order");
                }

                Payment payment = paymentRepository.findByOrderId(orderId)
                                .orElseThrow(() -> new ResourceNotFoundException("Payment not found for order"));

                if (payment.getMethod() != PaymentMethod.COD
                                && payment.getStatus() != PaymentStatus.SUCCESS
                                && payment.getStatus() != PaymentStatus.REFUNDED) {
                        pineLabsPaymentService.syncPaymentStatusForOrder(order, payment);
                }

                Order refreshedOrder = orderRepository.findById(orderId).orElse(order);
                Payment refreshedPayment = paymentRepository.findByOrderId(orderId).orElse(payment);
                return mapToDTO(refreshedOrder, refreshedOrder.getOrderItems(), refreshedPayment);
        }

        @Transactional
        public OrderResponseDTO retryOrderPayment(String username, UUID orderId, String returnUrl) {
                Order order = orderRepository.findById(orderId)
                                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));

                User user = userRepository.findByEmailIgnoreCase(username)
                                .orElseGet(() -> userRepository.findByPhone(username)
                                                .orElseThrow(() -> new ResourceNotFoundException("User not found")));

                if (!order.getUser().getId().equals(user.getId())) {
                        throw new org.springframework.security.access.AccessDeniedException(
                                        "You do not have access to this order");
                }

                Payment payment = paymentRepository.findByOrderId(orderId)
                                .orElseThrow(() -> new ResourceNotFoundException("Payment not found for order"));

                if (payment.getMethod() == PaymentMethod.COD) {
                        throw new BadRequestException("Cannot initiate online payment for COD order");
                }
                if (payment.getStatus() == PaymentStatus.SUCCESS
                                || payment.getStatus() == PaymentStatus.REFUND_PENDING
                                || payment.getStatus() == PaymentStatus.REFUNDED
                                || payment.getStatus() == PaymentStatus.REFUND_FAILED) {
                        throw new BadRequestException("Payment is already completed for this order");
                }
                if (order.getOrderStatus() != OrderStatus.PLACED && order.getOrderStatus() != OrderStatus.PAYMENT_FAILED) {
                        throw new BadRequestException("Cannot retry payment for order in status: " + order.getOrderStatus());
                }

                // Sync active pending transaction first so a completed payment is never double-charged
                if (payment.getPgTransactionId() != null && !payment.getPgTransactionId().isBlank()
                                && payment.getStatus() == PaymentStatus.PENDING) {
                        pineLabsPaymentService.syncPaymentStatusForOrder(order, payment);
                        payment = paymentRepository.findByOrderId(orderId).orElse(payment);
                        order = orderRepository.findById(orderId).orElse(order);
                        if (payment.getStatus() == PaymentStatus.SUCCESS) {
                                throw new BadRequestException("Payment is already completed for this order");
                        }
                }

                // If previous failure/expiry restocked items, re-reserve inventory before opening a new checkout
                if (order.getOrderStatus() == OrderStatus.PAYMENT_FAILED) {
                        if (order.getOrderItems() != null) {
                                for (OrderItem item : order.getOrderItems()) {
                                        deductVariantStock(item.getVariant().getId(), item.getQty());
                                }
                        }
                        order.setOrderStatus(OrderStatus.PLACED);
                        order.setUpdatedAt(LocalDateTime.now());
                        orderRepository.save(order);

                        statusHistoryRepository.save(OrderStatusHistory.builder()
                                        .order(order)
                                        .status(OrderStatus.PLACED)
                                        .changedAt(LocalDateTime.now())
                                        .note("Payment retry initiated by customer")
                                        .updatedBy(username)
                                        .build());
                }

                String paymentUrl = pineLabsPaymentService.createPaymentOrder(order, payment, returnUrl);
                OrderResponseDTO dto = mapToDTO(order, order.getOrderItems(), payment);
                dto.setPaymentUrl(paymentUrl);
                return dto;
        }

        private ProductVariant deductVariantStock(UUID variantId, int qty) {
                ProductVariant variant = productVariantRepository.findForUpdateById(variantId)
                                .orElseThrow(() -> new ResourceNotFoundException("Variant not found: " + variantId));

                if (variant.getStockQty() < qty) {
                        throw new BadRequestException("Insufficient stock for " + variant.getVariantName()
                                        + ". Only " + variant.getStockQty() + " left.");
                }

                int newQty = variant.getStockQty() - qty;
                variant.setStockQty(newQty);
                if (newQty == 0) {
                        variant.setStockStatus(com.api.manojmobiles.entity.enums.StockStatus.OUT_OF_STOCK);
                } else if (newQty <= 5) {
                        variant.setStockStatus(com.api.manojmobiles.entity.enums.StockStatus.LIMITED_STOCK);
                }
                productVariantRepository.save(variant);

                InventoryLog logEntry = InventoryLog.builder()
                                .variant(variant)
                                .changeQty(-qty)
                                .reason(com.api.manojmobiles.entity.enums.InventoryReason.SALE)
                                .build();
                inventoryLogRepository.save(logEntry);
                return variant;
        }

        @Transactional(readOnly = true)
        public Page<OrderResponseDTO> getUserOrders(String username, Pageable pageable) {
                User user = userRepository.findByEmail(username)
                                .orElseGet(() -> userRepository.findByPhone(username)
                                                .orElseThrow(() -> new ResourceNotFoundException("User not found")));

                return orderRepository.findByUserIdOrderByPlacedAtDesc(user.getId(), pageable)
                                .map(order -> mapToDTO(order, order.getOrderItems(),
                                                paymentRepository.findByOrderId(order.getId()).orElse(null)));
        }

        @Transactional(readOnly = true)
        public OrderResponseDTO getOrderById(String username, UUID orderId) {
                Order order = orderRepository.findById(orderId)
                                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));

                User user = userRepository.findByEmail(username)
                                .orElseGet(() -> userRepository.findByPhone(username)
                                                .orElseThrow(() -> new ResourceNotFoundException("User not found")));

                if (!order.getUser().getId().equals(user.getId())) {
                        throw new org.springframework.security.access.AccessDeniedException(
                                        "You do not have access to this order");
                }

                return mapToDTO(order, order.getOrderItems(),
                                paymentRepository.findByOrderId(order.getId()).orElse(null));
        }

        @Transactional(readOnly = true)
        public OrderResponseDTO getOrderByIdForAdmin(UUID orderId) {
                Order order = orderRepository.findById(orderId)
                                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));

                return mapToDTO(order, order.getOrderItems(),
                                paymentRepository.findByOrderId(order.getId()).orElse(null));
        }

        @Transactional(readOnly = true)
        public Page<OrderResponseDTO> getAllOrders(Pageable pageable) {
                return orderRepository.findAll(pageable)
                                .map(order -> mapToDTO(order, order.getOrderItems(),
                                                paymentRepository.findByOrderId(order.getId()).orElse(null)));
        }

        @Transactional
        public OrderResponseDTO updateOrderStatus(UUID orderId, OrderStatus newStatus, String note, String updatedBy) {
                Order order = orderRepository.findById(orderId)
                                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));

                OrderStatus previousStatus = order.getOrderStatus();
                if (newStatus == OrderStatus.CANCELLED && previousStatus == OrderStatus.CANCELLED) {
                        return mapToDTO(order, order.getOrderItems(),
                                        paymentRepository.findByOrderId(order.getId()).orElse(null));
                }

                order.setOrderStatus(newStatus);
                order.setUpdatedAt(LocalDateTime.now());
                orderRepository.save(order);

                OrderStatusHistory history = OrderStatusHistory.builder()
                                .order(order)
                                .status(newStatus)
                                .changedAt(LocalDateTime.now())
                                .note(note)
                                .updatedBy(updatedBy)
                                .build();
                statusHistoryRepository.save(history);

                deliveryService.broadcastTrackingEvent(order,
                                com.api.manojmobiles.dto.delivery.TrackingEventDTO.builder()
                                                .eventType(com.api.manojmobiles.dto.delivery.TrackingEventType.STATUS_CHANGE)
                                                .orderId(order.getId())
                                                .orderNumber(order.getOrderNumber())
                                                .status(newStatus)
                                                .eta(order.getExpectedDeliveryDate())
                                                .message(note != null && !note.isBlank()
                                                                ? note
                                                                : "Order status updated to " + newStatus.name())
                                                .timestamp(LocalDateTime.now())
                                                .build());

                // Send Notification
                notificationService.createNotification(
                                order.getUser(),
                                "Order Status Updated",
                                "Your order " + order.getOrderNumber() + " is now " + newStatus.name() + ".",
                                NotificationType.ORDER_UPDATE);

                if (newStatus == OrderStatus.CANCELLED) {
                        restockOrderItems(order);
                        Payment payment = paymentRepository.findByOrderId(orderId).orElse(null);
                        boolean refundablePayment = processCancellationRefundAndSync(
                                        order, payment, note != null && !note.isBlank() ? note : "Cancelled by admin");

                        if (order.getUser().getPhone() != null) {
                                String refundAmount = refundablePayment ? order.getTotalAmount().toString() : "0";
                                smsService.sendSms(order.getUser().getPhone(), SmsTemplate.ORDER_CANCELLED,
                                                order.getOrderNumber(), refundAmount);
                                if (whatsAppService != null) {
                                        whatsAppService.sendOrderCancelled(order.getUser().getPhone(), order.getUser().getName(),
                                                        order.getOrderNumber(), refundAmount);
                                }
                        }
                } else {
                        if (order.getUser().getPhone() != null) {
                                smsService.sendSms(order.getUser().getPhone(), SmsTemplate.ORDER_STATUS_UPDATE,
                                                order.getOrderNumber(), newStatus.name(), "manojmobiles.com", "+919876543210");

                                // WhatsApp: Generic status update
                                if (whatsAppService != null) {
                                        whatsAppService.sendStatusUpdate(order.getUser().getPhone(), order.getUser().getName(),
                                                        order.getOrderNumber(), newStatus.name());
                                }
                        }

                        if (newStatus == OrderStatus.CONFIRMED) {
                                tryAutoDispatchShiprocket(order);
                        }
                }

                return mapToDTO(order, order.getOrderItems(),
                                paymentRepository.findByOrderId(order.getId()).orElse(null));
        }

        @Transactional
        public OrderResponseDTO syncOrderRefund(UUID orderId) {
                Order order = orderRepository.findById(orderId)
                                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));
                Payment payment = paymentRepository.findByOrderId(orderId)
                                .orElseThrow(() -> new ResourceNotFoundException("Payment not found for order"));
                if (pineLabsPaymentService != null) {
                        pineLabsPaymentService.syncRefundEntity(payment);
                }
                Payment refreshed = paymentRepository.findByOrderId(orderId).orElse(payment);
                return mapToDTO(order, order.getOrderItems(), refreshed);
        }

        @Transactional
        public OrderResponseDTO retryOrderRefund(UUID orderId, String reason) {
                Order order = orderRepository.findById(orderId)
                                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));
                if (order.getOrderStatus() != OrderStatus.CANCELLED && order.getOrderStatus() != OrderStatus.RETURNED) {
                        throw new BadRequestException("Refund retry is only allowed for CANCELLED or RETURNED orders");
                }
                Payment payment = paymentRepository.findByOrderId(orderId)
                                .orElseThrow(() -> new ResourceNotFoundException("Payment not found for order"));
                if (pineLabsPaymentService != null) {
                        pineLabsPaymentService.initiateRefund(
                                        order,
                                        payment,
                                        null,
                                        null,
                                        reason != null && !reason.isBlank() ? reason : "Admin refund retry",
                                        true);
                }
                Payment refreshed = paymentRepository.findByOrderId(orderId).orElse(payment);
                return mapToDTO(order, order.getOrderItems(), refreshed);
        }

        @Transactional
        public OrderResponseDTO updateOrderItemProtectionStatus(
                        UUID orderId, UUID itemId, UpdateOrderItemProtectionStatusRequestDTO request) {
                Order order = orderRepository.findById(orderId)
                                .orElseThrow(() -> new ResourceNotFoundException("Order not found"));
                OrderItem orderItem = orderItemRepository.findById(itemId)
                                .orElseThrow(() -> new ResourceNotFoundException("Order item not found"));

                if (orderItem.getOrder() == null || !orderItem.getOrder().getId().equals(orderId)) {
                        throw new BadRequestException("Order item does not belong to order " + orderId);
                }
                if (orderItem.getProtectionPlanId() == null) {
                        throw new BadRequestException("No protection plan is attached to this order item");
                }

                orderItem.setProtectionActivationStatus(request.getProtectionActivationStatus());
                if (request.getProtectionPolicyNumber() != null) {
                        String trimmed = request.getProtectionPolicyNumber().trim();
                        orderItem.setProtectionPolicyNumber(trimmed.isEmpty() ? null : trimmed);
                }
                orderItemRepository.save(orderItem);

                Payment payment = paymentRepository.findByOrderId(orderId).orElse(null);
                return mapToDTO(order, order.getOrderItems(), payment);
        }

        private void restockOrderItems(Order order) {
                if (order.getOrderItems() == null) {
                        return;
                }
                for (OrderItem item : order.getOrderItems()) {
                        ProductVariant variant = productVariantRepository.findForUpdateById(item.getVariant().getId())
                                        .orElseThrow(() -> new ResourceNotFoundException("Variant not found"));

                        variant.setStockQty(variant.getStockQty() + item.getQty());
                        if (variant.getStockQty() > 5) {
                                variant.setStockStatus(com.api.manojmobiles.entity.enums.StockStatus.IN_STOCK);
                        } else if (variant.getStockQty() > 0 && variant
                                        .getStockStatus() == com.api.manojmobiles.entity.enums.StockStatus.OUT_OF_STOCK) {
                                variant.setStockStatus(com.api.manojmobiles.entity.enums.StockStatus.LIMITED_STOCK);
                        }
                        productVariantRepository.save(variant);

                        InventoryLog logEntry = InventoryLog.builder()
                                        .variant(variant)
                                        .changeQty(item.getQty())
                                        .reason(com.api.manojmobiles.entity.enums.InventoryReason.RETURN)
                                        .build();
                        inventoryLogRepository.save(logEntry);
                }
        }

        private boolean processCancellationRefundAndSync(Order order, Payment payment, String reason) {
                boolean wasPaid = false;
                if (payment != null && payment.getMethod() != PaymentMethod.COD) {
                        if (payment.getStatus() == PaymentStatus.SUCCESS
                                        || payment.getStatus() == PaymentStatus.REFUND_PENDING
                                        || payment.getStatus() == PaymentStatus.REFUNDED
                                        || payment.getStatus() == PaymentStatus.REFUND_FAILED) {
                                wasPaid = true;
                                if (pineLabsPaymentService != null) {
                                        pineLabsPaymentService.initiateRefund(
                                                        order,
                                                        payment,
                                                        null,
                                                        order.getId() != null ? order.getId().toString() : null,
                                                        reason,
                                                        false);
                                }
                        } else if (payment.getStatus() == PaymentStatus.PENDING) {
                                payment.setStatus(PaymentStatus.FAILED);
                                paymentRepository.save(payment);
                        }
                }

                if (shiprocketService != null) {
                        shiprocketService.cancelOrderIfSynced(order);
                }
                return wasPaid;
        }

        private void tryAutoDispatchShiprocket(Order order) {
                if (shiprocketProperties == null || !shiprocketProperties.isAutoCreateOnConfirm()
                                || shiprocketService == null || !shiprocketService.isConfigured()
                                || order.getDeliveryType() != com.api.manojmobiles.entity.enums.DeliveryType.STANDARD) {
                        return;
                }
                try {
                        shiprocketService.dispatchOrder(order.getId(), null);
                } catch (Exception ex) {
                        log.warn("Auto Shiprocket dispatch skipped/failed for order {}: {}",
                                        order.getOrderNumber(), ex.getMessage());
                }
        }

        private String generateOrderNumber() {
                String datePart = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
                String orderNumber;
                do {
                        int randomNum = 10000 + new Random().nextInt(90000); // 5 digits
                        orderNumber = "ORD-" + datePart + "-" + randomNum;
                } while (orderRepository.existsByOrderNumber(orderNumber));
                return orderNumber;
        }

        private OrderResponseDTO mapToDTO(Order order, List<OrderItem> items, Payment payment) {
                List<OrderItemResponseDTO> itemDTOs = new ArrayList<>();
                if (items != null) {
                        itemDTOs = items.stream().map(item -> OrderItemResponseDTO.builder()
                                        .id(item.getId())
                                        .variantId(item.getVariant().getId())
                                        .sku(item.getVariant().getSku())
                                        .variantName(item.getVariant().getVariantName())
                                        .productName(item.getVariant().getProduct().getName())
                                        .primaryImageUrl(item.getVariant().getImages() != null
                                                        && !item.getVariant().getImages().isEmpty()
                                                                        ? item.getVariant().getImages().get(0).getUrl()
                                                                        : null)
                                        .qty(item.getQty())
                                        .price(item.getPrice())
                                        .subtotal(item.getSubtotal())
                                        .protectionPlanId(item.getProtectionPlanId())
                                        .protectionPlanName(item.getProtectionPlanName())
                                        .protectionPlanProvider(item.getProtectionPlanProvider())
                                        .protectionPlanTenure(item.getProtectionPlanTenure())
                                        .protectionPlanPrice(item.getProtectionPlanPrice())
                                        .protectionPolicyNumber(item.getProtectionPolicyNumber())
                                        .protectionActivationStatus(item.getProtectionActivationStatus())
                                        .build()).collect(Collectors.toList());
                }

                User customer = order.getUser();
                Address addr = order.getAddress();
                AddressResponseDTO addressDTO = null;
                if (addr != null) {
                        Double effectiveLat = addr.getLat() != null ? addr.getLat() : addr.getLatitude();
                        Double effectiveLng = addr.getLng() != null ? addr.getLng() : addr.getLongitude();
                        String recipientName = (addr.getRecipientName() != null && !addr.getRecipientName().isBlank())
                                        ? addr.getRecipientName()
                                        : (customer != null ? customer.getName() : null);
                        String addressPhone = (addr.getPhone() != null && !addr.getPhone().isBlank())
                                        ? addr.getPhone()
                                        : (customer != null ? customer.getPhone() : null);
                        addressDTO = AddressResponseDTO.builder()
                                        .id(addr.getId())
                                        .label(addr.getLabel())
                                        .recipientName(recipientName)
                                        .phone(addressPhone)
                                        .landmark(addr.getLandmark())
                                        .addressLine(addr.getAddressLine())
                                        .city(addr.getCity())
                                        .state(addr.getState())
                                        .pincode(addr.getPincode())
                                        .lat(effectiveLat)
                                        .lng(effectiveLng)
                                        .latitude(effectiveLat)
                                        .longitude(effectiveLng)
                                        .isDefault(addr.getIsDefault())
                                        .build();
                }

                List<com.api.manojmobiles.dto.order.OrderStatusHistoryDTO> historyDTOs = statusHistoryRepository != null
                                && order.getId() != null
                                                ? statusHistoryRepository.findByOrderIdOrderByChangedAtAsc(order.getId())
                                                                .stream()
                                                                .map(h -> com.api.manojmobiles.dto.order.OrderStatusHistoryDTO
                                                                                .builder()
                                                                                .status(h.getStatus())
                                                                                .changedAt(h.getChangedAt())
                                                                                .note(h.getNote())
                                                                                .updatedBy(h.getUpdatedBy())
                                                                                .build())
                                                                .collect(Collectors.toList())
                                                : new ArrayList<>();

                return OrderResponseDTO.builder()
                                .id(order.getId())
                                .orderNumber(order.getOrderNumber())
                                .orderStatus(order.getOrderStatus())
                                .userId(customer != null ? customer.getId() : null)
                                .customerName(customer != null ? customer.getName() : null)
                                .customerEmail(customer != null ? customer.getEmail() : null)
                                .customerPhone(customer != null ? customer.getPhone() : null)
                                .address(addressDTO)
                                .totalAmount(order.getTotalAmount())
                                .discountAmount(order.getDiscountAmount())
                                .deliveryCharge(order.getDeliveryCharge())
                                .gstAmount(order.getGstAmount())
                                .invoiceNumber(order.getInvoiceNumber())
                                .invoiceDate(order.getInvoiceDate())
                                .appliedBankCardId(order.getAppliedBankCardId())
                                .appliedCardName(order.getAppliedCardName())
                                .appliedCardType(order.getAppliedCardType())
                                .appliedCardImageUrl(order.getAppliedCardImageUrl())
                                .paymentMethod(payment != null ? payment.getMethod() : null)
                                .paymentStatus(payment != null ? payment.getStatus() : null)
                                .txnId(payment != null ? payment.getTxnId() : null)
                                .pgTransactionId(payment != null ? payment.getPgTransactionId() : null)
                                .paymentMode(payment != null ? payment.getPaymentMode() : null)
                                .paidAt(payment != null ? payment.getPaidAt() : null)
                                .refundId(payment != null ? payment.getRefundId() : null)
                                .refundedAt(payment != null ? payment.getRefundedAt() : null)
                                .placedAt(order.getPlacedAt())
                                .updatedAt(order.getUpdatedAt())
                                .deliveryType(order.getDeliveryType())
                                .trackingId(order.getTrackingId())
                                .courierPartner(order.getCourierPartner())
                                .shiprocketOrderId(order.getShiprocketOrderId())
                                .shiprocketShipmentId(order.getShiprocketShipmentId())
                                .shippingLabelUrl(order.getShippingLabelUrl())
                                .courierTrackingUrl(order.getCourierTrackingUrl())
                                .shiprocketStatus(order.getShiprocketStatus())
                                .expectedDeliveryDate(order.getExpectedDeliveryDate())
                                .deliveryPartnerInfo(
                                                order.getDeliveryPartner() != null
                                                                ? com.api.manojmobiles.dto.order.DeliveryPartnerInfoDTO
                                                                                .builder()
                                                                                .id(order.getDeliveryPartner().getId())
                                                                                .name(order.getDeliveryPartner()
                                                                                                .getName())
                                                                                .phone(order.getDeliveryPartner()
                                                                                                .getPhone())
                                                                                .vehicleNo(order.getDeliveryPartner()
                                                                                                .getVehicleNo())
                                                                                .build()
                                                                : null)
                                .orderItems(itemDTOs)
                                .statusHistory(historyDTOs)
                                .build();
        }
}
