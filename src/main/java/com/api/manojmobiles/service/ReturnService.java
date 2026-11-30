package com.api.manojmobiles.service;

import com.api.manojmobiles.dto.returnreq.CreateReturnRequestDTO;
import com.api.manojmobiles.dto.returnreq.ReturnRequestResponseDTO;
import com.api.manojmobiles.dto.returnreq.UpdateReturnStatusRequestDTO;
import com.api.manojmobiles.entity.*;
import com.api.manojmobiles.entity.enums.OrderStatus;
import com.api.manojmobiles.entity.enums.ReturnStatus;
import com.api.manojmobiles.exception.BadRequestException;
import com.api.manojmobiles.exception.ResourceNotFoundException;
import com.api.manojmobiles.entity.enums.NotificationType;
import com.api.manojmobiles.repository.*;
import com.api.manojmobiles.service.shiprocket.ShiprocketService;
import com.api.manojmobiles.service.sms.SmsService;
import com.api.manojmobiles.service.sms.SmsTemplate;
import com.api.manojmobiles.service.whatsapp.WhatsAppService;
import com.api.manojmobiles.service.whatsapp.WhatsAppTemplate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class ReturnService {

    private final ReturnRequestRepository returnRequestRepository;
    private final OrderItemRepository orderItemRepository;
    private final UserRepository userRepository;
    private final ProductVariantRepository productVariantRepository;
    private final InventoryLogRepository inventoryLogRepository;
    private final ShipmentRepository shipmentRepository;
    private final PaymentRepository paymentRepository;
    private final PineLabsPaymentService pineLabsPaymentService;
    private final OrderStatusHistoryRepository orderStatusHistoryRepository;
    private final NotificationService notificationService;
    private final SmsService smsService;
    private final WhatsAppService whatsAppService;
    private final ShiprocketService shiprocketService;
    private final StoreSettingService storeSettingService;

    @Transactional
    public ReturnRequestResponseDTO createReturnRequest(String username, CreateReturnRequestDTO request) {
        User user = userRepository.findByEmail(username)
                .orElseGet(() -> userRepository.findByPhone(username)
                        .orElseThrow(() -> new ResourceNotFoundException("User not found")));

        OrderItem orderItem = orderItemRepository.findById(request.getOrderItemId())
                .orElseThrow(() -> new ResourceNotFoundException("Order item not found"));

        if (!orderItem.getOrder().getUser().getId().equals(user.getId())) {
            throw new org.springframework.security.access.AccessDeniedException("You do not have access to this order item");
        }

        Order order = orderItem.getOrder();
        if (order.getOrderStatus() != OrderStatus.DELIVERED) {
            throw new BadRequestException("Return can only be requested for DELIVERED orders");
        }

        Product product = orderItem.getVariant().getProduct();
        if (Boolean.FALSE.equals(product.getIsReturnable())) {
            throw new BadRequestException("This product is not returnable");
        }

        // Return Window Enforcement (supports both Hyperlocal Shipment and Standard Shiprocket orders)
        LocalDateTime deliveredAt = resolveDeliveredAt(order);
        if (deliveredAt == null) {
            throw new BadRequestException("Order is marked DELIVERED but delivery timestamp is missing");
        }

        int policyDays = (product.getReturnPolicyDays() != null && product.getReturnPolicyDays() > 0)
                ? product.getReturnPolicyDays()
                : 7;
        long daysSinceDelivery = ChronoUnit.DAYS.between(deliveredAt, LocalDateTime.now());
        if (daysSinceDelivery > policyDays) {
            throw new BadRequestException("Return window has expired");
        }

        boolean existsActiveReturn = returnRequestRepository.existsByOrderItemIdAndStatusNot(
                orderItem.getId(), ReturnStatus.REJECTED);
        
        if (existsActiveReturn) {
            throw new BadRequestException("An active return request already exists for this item");
        }

        ReturnRequest returnReq = ReturnRequest.builder()
                .orderItem(orderItem)
                .reason(request.getReason())
                .status(ReturnStatus.REQUESTED)
                .refundAmount(orderItem.getSubtotal())
                .build();

        returnReq = returnRequestRepository.save(returnReq);

        notifyReturnLifecycle(returnReq, ReturnStatus.REQUESTED);

        log.info("Return request {} created by user {}", returnReq.getId(), username);

        return mapToDTO(returnReq);
    }

    @Transactional(readOnly = true)
    public Page<ReturnRequestResponseDTO> getUserReturnRequests(String username, Pageable pageable) {
        User user = userRepository.findByEmail(username)
                .orElseGet(() -> userRepository.findByPhone(username)
                        .orElseThrow(() -> new ResourceNotFoundException("User not found")));

        return returnRequestRepository.findByOrderItemOrderUserIdOrderByRequestedAtDesc(user.getId(), pageable)
                .map(this::mapToDTO);
    }

    @Transactional(readOnly = true)
    public ReturnRequestResponseDTO getReturnRequestById(String username, UUID id) {
        ReturnRequest request = returnRequestRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Return request not found"));

        User user = userRepository.findByEmail(username)
                .orElseGet(() -> userRepository.findByPhone(username)
                        .orElseThrow(() -> new ResourceNotFoundException("User not found")));

        if (!request.getOrderItem().getOrder().getUser().getId().equals(user.getId())) {
            throw new org.springframework.security.access.AccessDeniedException("You do not have access to this return request");
        }

        return mapToDTO(request);
    }

    @Transactional(readOnly = true)
    public Page<ReturnRequestResponseDTO> getAllReturnRequests(ReturnStatus status, Pageable pageable) {
        if (status != null) {
            return returnRequestRepository.findByStatusOrderByRequestedAtDesc(status, pageable)
                    .map(this::mapToDTO);
        }
        return returnRequestRepository.findAll(pageable)
                .map(this::mapToDTO);
    }

    @Transactional
    public ReturnRequestResponseDTO updateReturnStatus(UUID returnId, UpdateReturnStatusRequestDTO request, String updatedBy) {
        ReturnRequest returnReq = returnRequestRepository.findById(returnId)
                .orElseThrow(() -> new ResourceNotFoundException("Return request not found"));

        ReturnStatus currentStatus = returnReq.getStatus();
        ReturnStatus newStatus = request.getStatus();

        // Valid transitions check
        boolean isValidTransition = false;
        if (currentStatus == ReturnStatus.REQUESTED && (newStatus == ReturnStatus.APPROVED || newStatus == ReturnStatus.REJECTED)) {
            isValidTransition = true;
        } else if (currentStatus == ReturnStatus.APPROVED && newStatus == ReturnStatus.PICKED) {
            isValidTransition = true;
        } else if (currentStatus == ReturnStatus.PICKED && newStatus == ReturnStatus.REFUNDED) {
            isValidTransition = true;
        }

        if (!isValidTransition) {
            throw new BadRequestException("Invalid status transition from " + currentStatus + " to " + newStatus);
        }

        returnReq.setStatus(newStatus);
        returnReq.setAdminNote(request.getAdminNote());

        if (newStatus == ReturnStatus.APPROVED && shiprocketService != null) {
            shiprocketService.createReverseReturnOrder(returnReq);
        }

        // Restock inventory & initiate Pine Labs refund on REFUNDED
        if (newStatus == ReturnStatus.REFUNDED) {
            ProductVariant variant = productVariantRepository.findForUpdateById(returnReq.getOrderItem().getVariant().getId())
                    .orElseThrow(() -> new ResourceNotFoundException("Variant not found"));

            variant.setStockQty(variant.getStockQty() + returnReq.getOrderItem().getQty());
            if (variant.getStockQty() > 0 && variant.getStockStatus() == com.api.manojmobiles.entity.enums.StockStatus.OUT_OF_STOCK) {
                variant.setStockStatus(com.api.manojmobiles.entity.enums.StockStatus.IN_STOCK);
            } else if (variant.getStockQty() > 5 && variant.getStockStatus() == com.api.manojmobiles.entity.enums.StockStatus.LIMITED_STOCK) {
                variant.setStockStatus(com.api.manojmobiles.entity.enums.StockStatus.IN_STOCK);
            }
            productVariantRepository.save(variant);

            InventoryLog logEntry = InventoryLog.builder()
                    .variant(variant)
                    .changeQty(returnReq.getOrderItem().getQty())
                    .reason(com.api.manojmobiles.entity.enums.InventoryReason.RETURN)
                    .build();
            inventoryLogRepository.save(logEntry);

            Order order = returnReq.getOrderItem().getOrder();
            if (paymentRepository != null && pineLabsPaymentService != null && order != null) {
                Payment payment = paymentRepository.findByOrderId(order.getId()).orElse(null);
                if (payment != null) {
                    pineLabsPaymentService.initiateRefund(
                            order,
                            payment,
                            returnReq.getRefundAmount(),
                            returnReq.getId() != null ? returnReq.getId().toString() : null,
                            "Return refunded: " + returnReq.getReason(),
                            false
                    );
                }
            }
        }

        returnReq = returnRequestRepository.save(returnReq);

        notifyReturnLifecycle(returnReq, newStatus);

        log.info("Return request {} status updated to {} by {}", returnReq.getId(), newStatus, updatedBy);

        return mapToDTO(returnReq);
    }

    private LocalDateTime resolveDeliveredAt(Order order) {
        if (shipmentRepository != null) {
            Shipment shipment = shipmentRepository.findByOrderId(order.getId()).orElse(null);
            if (shipment != null && shipment.getDeliveredAt() != null) {
                return shipment.getDeliveredAt();
            }
        }
        if (orderStatusHistoryRepository != null) {
            List<OrderStatusHistory> histories = orderStatusHistoryRepository.findByOrderIdOrderByChangedAtAsc(order.getId());
            for (int i = histories.size() - 1; i >= 0; i--) {
                OrderStatusHistory h = histories.get(i);
                if (h.getStatus() == OrderStatus.DELIVERED && h.getChangedAt() != null) {
                    return h.getChangedAt();
                }
            }
        }
        return order.getUpdatedAt();
    }

    private void notifyReturnLifecycle(ReturnRequest returnReq, ReturnStatus status) {
        OrderItem item = returnReq.getOrderItem();
        Order order = item != null ? item.getOrder() : null;
        User user = order != null ? order.getUser() : null;
        if (order == null || user == null) {
            return;
        }

        String returnId = returnReq.getId() != null ? returnReq.getId().toString() : "";
        String orderNumber = order.getOrderNumber();
        String phone = user.getPhone();
        String name = user.getName();

        if (status == ReturnStatus.REQUESTED) {
            if (notificationService != null) {
                notificationService.createNotification(user, "Return Requested",
                        "Your return request for order " + orderNumber + " has been received.",
                        NotificationType.ORDER_UPDATE);
            }
            if (phone != null && !phone.isBlank()) {
                if (smsService != null) {
                    smsService.sendSms(phone, SmsTemplate.RETURN_REQUEST_RECEIVED, orderNumber, "24", returnId);
                }
                if (whatsAppService != null) {
                    whatsAppService.sendTemplate(phone, name, WhatsAppTemplate.RETURN_REQUEST_RECEIVED, returnId, orderNumber);
                }
            }
        } else if (status == ReturnStatus.APPROVED) {
            if (notificationService != null) {
                notificationService.createNotification(user, "Return Approved",
                        "Your return request for order " + orderNumber + " has been approved for pickup.",
                        NotificationType.ORDER_UPDATE);
            }
            if (phone != null && !phone.isBlank()) {
                if (smsService != null) {
                    smsService.sendSms(phone, SmsTemplate.RETURN_APPROVED, returnId, orderNumber);
                }
                if (whatsAppService != null) {
                    whatsAppService.sendTemplate(phone, name, WhatsAppTemplate.RETURN_APPROVED, returnId, orderNumber);
                }
            }
        } else if (status == ReturnStatus.REJECTED) {
            String reason = (returnReq.getAdminNote() != null && !returnReq.getAdminNote().isBlank())
                    ? returnReq.getAdminNote()
                    : "Not eligible under return policy";
            String supportPhone = "+919876543210";
            if (storeSettingService != null) {
                StoreSetting settings = storeSettingService.getCurrentSettings();
                if (settings != null && settings.getSupportPhone() != null && !settings.getSupportPhone().isBlank()) {
                    supportPhone = settings.getSupportPhone();
                }
            }
            if (notificationService != null) {
                notificationService.createNotification(user, "Return Rejected",
                        "Your return request for order " + orderNumber + " was rejected. Reason: " + reason,
                        NotificationType.ORDER_UPDATE);
            }
            if (phone != null && !phone.isBlank()) {
                if (smsService != null) {
                    smsService.sendSms(phone, SmsTemplate.RETURN_REJECTED, returnId, orderNumber, reason, supportPhone);
                }
                if (whatsAppService != null) {
                    whatsAppService.sendTemplate(phone, name, WhatsAppTemplate.RETURN_REJECTED, returnId, orderNumber, reason);
                }
            }
        } else if (status == ReturnStatus.PICKED) {
            String amt = returnReq.getRefundAmount() != null ? returnReq.getRefundAmount().toString() : "0";
            if (notificationService != null) {
                notificationService.createNotification(user, "Return Picked Up",
                        "Your returned product for order " + orderNumber + " has been picked up. Refund will follow inspection.",
                        NotificationType.ORDER_UPDATE);
            }
            if (phone != null && !phone.isBlank() && smsService != null) {
                smsService.sendSms(phone, SmsTemplate.RETURN_PICKED, orderNumber, amt, "2-5");
            }
        }
    }

    private ReturnRequestResponseDTO mapToDTO(ReturnRequest returnReq) {
        ReturnRequestResponseDTO dto = new ReturnRequestResponseDTO();
        Order order = returnReq.getOrderItem().getOrder();
        User customer = order != null ? order.getUser() : null;
        ProductVariant variant = returnReq.getOrderItem().getVariant();
        dto.setId(returnReq.getId());
        dto.setOrderId(order != null ? order.getId() : null);
        dto.setOrderNumber(order != null ? order.getOrderNumber() : null);
        dto.setCustomerName(customer != null ? customer.getName() : null);
        dto.setCustomerEmail(customer != null ? customer.getEmail() : null);
        dto.setCustomerPhone(customer != null ? customer.getPhone() : null);
        dto.setOrderItemId(returnReq.getOrderItem().getId());
        dto.setSku(variant != null ? variant.getSku() : null);
        dto.setProductName(variant != null && variant.getProduct() != null ? variant.getProduct().getName() : null);
        dto.setVariantName(variant != null ? variant.getVariantName() : null);
        dto.setQty(returnReq.getOrderItem().getQty());
        dto.setReason(returnReq.getReason());
        dto.setStatus(returnReq.getStatus());
        dto.setRefundAmount(returnReq.getRefundAmount());
        dto.setRequestedAt(returnReq.getRequestedAt());
        dto.setAdminNote(returnReq.getAdminNote());
        dto.setReturnShiprocketOrderId(returnReq.getReturnShiprocketOrderId());
        dto.setReturnShiprocketShipmentId(returnReq.getReturnShiprocketShipmentId());
        dto.setReturnAwbCode(returnReq.getReturnAwbCode());
        return dto;
    }
}
