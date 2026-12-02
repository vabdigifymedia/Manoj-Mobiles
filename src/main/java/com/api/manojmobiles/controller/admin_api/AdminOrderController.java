package com.api.manojmobiles.controller.admin_api;

import com.api.manojmobiles.dto.ApiResponse;
import com.api.manojmobiles.dto.delivery.OrderTrackingSnapshotDTO;
import com.api.manojmobiles.dto.invoice.InvoiceResponseDTO;
import com.api.manojmobiles.dto.order.OrderResponseDTO;
import com.api.manojmobiles.dto.order.UpdateOrderStatusRequestDTO;
import com.api.manojmobiles.dto.protection.UpdateOrderItemProtectionStatusRequestDTO;
import com.api.manojmobiles.dto.shiprocket.ShiprocketDispatchRequestDTO;
import com.api.manojmobiles.dto.shiprocket.ShiprocketDispatchResponseDTO;
import com.api.manojmobiles.dto.shiprocket.ShiprocketServiceabilityResponseDTO;
import com.api.manojmobiles.dto.shiprocket.ShiprocketTrackingResponseDTO;
import com.api.manojmobiles.service.DeliveryService;
import com.api.manojmobiles.service.InvoiceService;
import com.api.manojmobiles.service.OrderService;
import com.api.manojmobiles.service.LiveLocationService;
import com.api.manojmobiles.service.shiprocket.ShiprocketService;
import com.api.manojmobiles.dto.order.LiveLocationResponseDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin/orders")
@RequiredArgsConstructor
@Tag(name = "Order (Admin)")
@PreAuthorize("hasRole('ADMIN')")
public class AdminOrderController {

    private final OrderService orderService;
    private final LiveLocationService liveLocationService;
    private final DeliveryService deliveryService;
    private final ShiprocketService shiprocketService;
    private final InvoiceService invoiceService;

    @GetMapping
    @Operation(summary = "Get all orders with pagination")
    public ResponseEntity<ApiResponse<Page<OrderResponseDTO>>> getAllOrders(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "placedAt"));
        Page<OrderResponseDTO> orders = orderService.getAllOrders(pageable);
        return ResponseEntity.ok(ApiResponse.success("All orders fetched successfully", orders));
    }

    @GetMapping("/{orderId}")
    @Operation(summary = "Get order by ID (Admin)")
    public ResponseEntity<ApiResponse<OrderResponseDTO>> getOrderById(@PathVariable UUID orderId) {
        OrderResponseDTO order = orderService.getOrderByIdForAdmin(orderId);
        return ResponseEntity.ok(ApiResponse.success("Order fetched successfully.", order));
    }

    @PutMapping("/{orderId}/status")
    @Operation(summary = "Update order status")
    public ResponseEntity<ApiResponse<OrderResponseDTO>> updateOrderStatus(
            Principal principal,
            @PathVariable UUID orderId,
            @Valid @RequestBody UpdateOrderStatusRequestDTO request) {
        OrderResponseDTO updatedOrder = orderService.updateOrderStatus(orderId, request.getStatus(), request.getNote(), principal.getName());
        return ResponseEntity.ok(ApiResponse.success("Order status updated successfully.", updatedOrder));
    }

    @PostMapping("/{orderId}/assign-partner")
    @Operation(summary = "Assign a delivery partner to a hyperlocal order")
    public ResponseEntity<ApiResponse<OrderResponseDTO>> assignDeliveryPartner(
            @PathVariable UUID orderId,
            @Valid @RequestBody com.api.manojmobiles.dto.order.AssignDeliveryPartnerRequestDTO request) {
        OrderResponseDTO updatedOrder = orderService.assignDeliveryPartner(orderId, request);
        return ResponseEntity.ok(ApiResponse.success("Delivery partner assigned successfully.", updatedOrder));
    }

    @GetMapping("/{orderId}/tracking")
    @Operation(summary = "Get complete tracking snapshot for an order (Admin)")
    public ResponseEntity<ApiResponse<OrderTrackingSnapshotDTO>> getOrderTracking(@PathVariable UUID orderId) {
        OrderTrackingSnapshotDTO snapshot = deliveryService.getOrderTrackingSnapshotForAdmin(orderId);
        return ResponseEntity.ok(ApiResponse.success("Order tracking snapshot fetched successfully", snapshot));
    }

    @GetMapping("/{orderId}/live-location")
    @Operation(summary = "Track the live location of an OUT_FOR_DELIVERY order")
    public ResponseEntity<ApiResponse<LiveLocationResponseDTO>> getLiveLocation(
            @PathVariable UUID orderId) {
        
        LiveLocationResponseDTO location = liveLocationService.getLiveLocation(orderId);
        if (location == null) {
            return ResponseEntity.ok(ApiResponse.success("Live location not available yet", null));
        }
        return ResponseEntity.ok(ApiResponse.success("Live location fetched successfully", location));
    }

    @GetMapping("/courier/serviceability")
    @Operation(summary = "Check Shiprocket courier serviceability, rates and ETAs")
    public ResponseEntity<ApiResponse<ShiprocketServiceabilityResponseDTO>> checkCourierServiceability(
            @RequestParam(required = false) String pickupPincode,
            @RequestParam String deliveryPincode,
            @RequestParam(required = false) Double weight,
            @RequestParam(defaultValue = "false") boolean cod) {
        ShiprocketServiceabilityResponseDTO result = shiprocketService.checkServiceability(
                pickupPincode, deliveryPincode, weight, cod);
        return ResponseEntity.ok(ApiResponse.success("Courier serviceability fetched successfully", result));
    }

    @PostMapping("/{orderId}/courier/dispatch")
    @Operation(summary = "Push order to Shiprocket, assign AWB, schedule pickup and generate shipping label")
    public ResponseEntity<ApiResponse<ShiprocketDispatchResponseDTO>> dispatchViaShiprocket(
            @PathVariable UUID orderId,
            @RequestBody(required = false) ShiprocketDispatchRequestDTO request) {
        ShiprocketDispatchResponseDTO dispatch = shiprocketService.dispatchOrder(orderId, request);
        return ResponseEntity.ok(ApiResponse.success(dispatch.getMessage(), dispatch));
    }

    @PostMapping("/{orderId}/courier/label")
    @Operation(summary = "Generate or refresh Shiprocket shipping label PDF URL")
    public ResponseEntity<ApiResponse<String>> generateCourierLabel(@PathVariable UUID orderId) {
        String labelUrl = shiprocketService.regenerateLabel(orderId);
        return ResponseEntity.ok(ApiResponse.success("Shipping label generated successfully", labelUrl));
    }

    @GetMapping("/{orderId}/courier/track")
    @Operation(summary = "Fetch live scan-by-scan Shiprocket tracking details for an order")
    public ResponseEntity<ApiResponse<ShiprocketTrackingResponseDTO>> trackOrderViaCourier(@PathVariable UUID orderId) {
        ShiprocketTrackingResponseDTO tracking = shiprocketService.trackOrder(orderId);
        return ResponseEntity.ok(ApiResponse.success("Courier tracking fetched successfully", tracking));
    }

    @PostMapping("/{orderId}/refund/sync")
    @Operation(summary = "Sync live Pine Labs refund status for a cancelled/returned order")
    public ResponseEntity<ApiResponse<OrderResponseDTO>> syncOrderRefund(@PathVariable UUID orderId) {
        OrderResponseDTO updated = orderService.syncOrderRefund(orderId);
        return ResponseEntity.ok(ApiResponse.success("Refund status synced successfully", updated));
    }

    @PostMapping("/{orderId}/refund/retry")
    @Operation(summary = "Retry a failed Pine Labs refund for a cancelled/returned order")
    public ResponseEntity<ApiResponse<OrderResponseDTO>> retryOrderRefund(
            @PathVariable UUID orderId,
            @RequestParam(required = false) String reason) {
        OrderResponseDTO updated = orderService.retryOrderRefund(orderId, reason);
        return ResponseEntity.ok(ApiResponse.success("Refund request submitted to Pine Labs", updated));
    }

    @PostMapping("/{orderId}/invoice/generate")
    @Operation(summary = "Generate or return sequential GST invoice for an order")
    public ResponseEntity<ApiResponse<InvoiceResponseDTO>> generateInvoice(@PathVariable UUID orderId) {
        return ResponseEntity.ok(ApiResponse.success(
                "Invoice generated successfully",
                invoiceService.generateInvoiceForAdmin(orderId)));
    }

    @GetMapping("/{orderId}/invoice")
    @Operation(summary = "Fetch GST invoice details for an order (non-mutating if unassigned)")
    public ResponseEntity<ApiResponse<InvoiceResponseDTO>> getInvoice(@PathVariable UUID orderId) {
        return ResponseEntity.ok(ApiResponse.success(
                "Invoice fetched successfully",
                invoiceService.getInvoiceForAdmin(orderId)));
    }

    @PatchMapping("/{orderId}/items/{itemId}/protection-status")
    @Operation(summary = "Update Onsitego protection activation status & policy number for an order item")
    public ResponseEntity<ApiResponse<OrderResponseDTO>> updateOrderItemProtectionStatus(
            @PathVariable UUID orderId,
            @PathVariable UUID itemId,
            @Valid @RequestBody UpdateOrderItemProtectionStatusRequestDTO request) {
        return ResponseEntity.ok(ApiResponse.success(
                "Protection plan status updated successfully",
                orderService.updateOrderItemProtectionStatus(orderId, itemId, request)));
    }
}
