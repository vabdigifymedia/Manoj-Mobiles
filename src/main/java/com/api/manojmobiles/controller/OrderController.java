package com.api.manojmobiles.controller;

import com.api.manojmobiles.dto.ApiResponse;
import com.api.manojmobiles.dto.cart.CartResponseDTO;
import com.api.manojmobiles.dto.delivery.DeliveryOptionsResponseDTO;
import com.api.manojmobiles.dto.delivery.OrderTrackingSnapshotDTO;
import com.api.manojmobiles.dto.invoice.InvoiceResponseDTO;
import com.api.manojmobiles.dto.order.OrderResponseDTO;
import com.api.manojmobiles.dto.order.PlaceOrderRequestDTO;
import com.api.manojmobiles.dto.order.LiveLocationResponseDTO;
import com.api.manojmobiles.dto.shiprocket.ShiprocketTrackingResponseDTO;
import com.api.manojmobiles.service.CartService;
import com.api.manojmobiles.service.DeliveryService;
import com.api.manojmobiles.service.InvoiceService;
import com.api.manojmobiles.service.LiveLocationService;
import com.api.manojmobiles.service.OrderService;
import com.api.manojmobiles.service.shiprocket.ShiprocketService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.security.Principal;
import java.util.UUID;

@RestController
@RequestMapping("/api/user/orders")
@RequiredArgsConstructor
@Tag(name = "Order (Customer)")
@PreAuthorize("hasRole('CUSTOMER')")
public class OrderController {

    private final OrderService orderService;
    private final LiveLocationService liveLocationService;
    private final DeliveryService deliveryService;
    private final CartService cartService;
    private final ShiprocketService shiprocketService;
    private final InvoiceService invoiceService;

    @PostMapping
    @Operation(summary = "Place a new order")
    public ResponseEntity<ApiResponse<OrderResponseDTO>> placeOrder(
            Principal principal,
            @Valid @RequestBody PlaceOrderRequestDTO request) {
        OrderResponseDTO order = orderService.placeOrder(principal.getName(), request);
        return new ResponseEntity<>(ApiResponse.success("Order placed successfully", order), HttpStatus.CREATED);
    }

    @GetMapping
    @Operation(summary = "Get user's order history")
    public ResponseEntity<ApiResponse<Page<OrderResponseDTO>>> getUserOrders(
            Principal principal,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "placedAt"));
        Page<OrderResponseDTO> orders = orderService.getUserOrders(principal.getName(), pageable);
        return ResponseEntity.ok(ApiResponse.success("Orders fetched successfully", orders));
    }

    @GetMapping("/{orderId}")
    @Operation(summary = "Get order details by ID")
    public ResponseEntity<ApiResponse<OrderResponseDTO>> getOrderById(
            Principal principal,
            @PathVariable UUID orderId) {
        OrderResponseDTO order = orderService.getOrderById(principal.getName(), orderId);
        return ResponseEntity.ok(ApiResponse.success("Order details fetched successfully", order));
    }

    @PostMapping("/{orderId}/mock-payment")
    @Operation(summary = "Mock endpoint to simulate successful payment for online orders (disabled in production)")
    public ResponseEntity<ApiResponse<OrderResponseDTO>> mockPayment(
            Principal principal,
            @PathVariable UUID orderId) {
        OrderResponseDTO updatedOrder = orderService.mockPayment(orderId);
        return ResponseEntity.ok(ApiResponse.success("Payment successful", updatedOrder));
    }

    @PostMapping("/{orderId}/verify-payment")
    @Operation(summary = "Verify live Pine Labs payment status after checkout redirect and return updated order")
    public ResponseEntity<ApiResponse<OrderResponseDTO>> verifyPayment(
            Principal principal,
            @PathVariable UUID orderId) {
        OrderResponseDTO updatedOrder = orderService.verifyOrderPayment(principal.getName(), orderId);
        return ResponseEntity.ok(ApiResponse.success("Payment status verified", updatedOrder));
    }

    @PostMapping("/{orderId}/retry-payment")
    @Operation(summary = "Generate a fresh Pine Labs checkout URL for an unpaid online order")
    public ResponseEntity<ApiResponse<OrderResponseDTO>> retryPayment(
            Principal principal,
            @PathVariable UUID orderId,
            @RequestParam(required = false) String returnUrl) {
        OrderResponseDTO updatedOrder = orderService.retryOrderPayment(principal.getName(), orderId, returnUrl);
        return ResponseEntity.ok(ApiResponse.success("Payment link generated", updatedOrder));
    }

    @PostMapping("/{orderId}/cancel")
    @Operation(summary = "Cancel an order before delivery")
    public ResponseEntity<ApiResponse<OrderResponseDTO>> cancelOrder(
            Principal principal,
            @PathVariable UUID orderId,
            @Valid @RequestBody com.api.manojmobiles.dto.order.CancelOrderRequestDTO request) {
        OrderResponseDTO cancelledOrder = orderService.cancelOrder(principal.getName(), orderId, request);
        return ResponseEntity.ok(ApiResponse.success("Order cancelled successfully", cancelledOrder));
    }

    @GetMapping("/delivery-options")
    @Operation(summary = "Get available delivery options (Hyperlocal vs Standard) for a saved address")
    public ResponseEntity<ApiResponse<DeliveryOptionsResponseDTO>> getDeliveryOptions(
            Principal principal,
            @RequestParam UUID addressId,
            @RequestParam(required = false) BigDecimal cartTotal) {
        BigDecimal effectiveTotal = cartTotal;
        if (effectiveTotal == null) {
            CartResponseDTO cart = cartService.getCart(principal.getName(), null);
            effectiveTotal = cart != null && cart.getCartTotal() != null ? cart.getCartTotal() : BigDecimal.ZERO;
        }
        DeliveryOptionsResponseDTO options = deliveryService.getDeliveryOptionsForAddress(
                principal.getName(), addressId, effectiveTotal);
        return ResponseEntity.ok(ApiResponse.success("Delivery options fetched successfully", options));
    }

    @GetMapping("/{orderId}/tracking")
    @Operation(summary = "Get complete tracking snapshot (store, destination, route polyline, agent, live location, ETA, progress, timeline)")
    public ResponseEntity<ApiResponse<OrderTrackingSnapshotDTO>> getOrderTracking(
            Principal principal,
            @PathVariable UUID orderId) {
        OrderTrackingSnapshotDTO snapshot = deliveryService.getOrderTrackingSnapshot(principal.getName(), orderId);
        return ResponseEntity.ok(ApiResponse.success("Order tracking snapshot fetched successfully", snapshot));
    }

    @GetMapping("/{orderId}/live-location")
    @Operation(summary = "Track the live location of an OUT_FOR_DELIVERY order")
    public ResponseEntity<ApiResponse<LiveLocationResponseDTO>> getLiveLocation(
            Principal principal,
            @PathVariable UUID orderId) {
        // First verify user owns this order
        orderService.getOrderById(principal.getName(), orderId);
        
        LiveLocationResponseDTO location = liveLocationService.getLiveLocation(orderId);
        if (location == null) {
            return ResponseEntity.ok(ApiResponse.success("Live location not available yet", null));
        }
        return ResponseEntity.ok(ApiResponse.success("Live location fetched successfully", location));
    }

    @GetMapping("/{orderId}/courier-tracking")
    @Operation(summary = "Fetch live Shiprocket courier scan timeline for a STANDARD delivery order")
    public ResponseEntity<ApiResponse<ShiprocketTrackingResponseDTO>> getCourierTracking(
            Principal principal,
            @PathVariable UUID orderId) {
        orderService.getOrderById(principal.getName(), orderId);
        ShiprocketTrackingResponseDTO tracking = shiprocketService.trackOrder(orderId);
        return ResponseEntity.ok(ApiResponse.success("Courier tracking fetched successfully", tracking));
    }

    @GetMapping("/{orderId}/invoice")
    @Operation(summary = "Fetch GST invoice for customer's paid/confirmed order (generates sequentially if missing)")
    public ResponseEntity<ApiResponse<InvoiceResponseDTO>> getOrderInvoice(
            Principal principal,
            @PathVariable UUID orderId) {
        return ResponseEntity.ok(ApiResponse.success(
                "Invoice fetched successfully",
                invoiceService.getInvoiceForCustomer(principal.getName(), orderId)));
    }
}
