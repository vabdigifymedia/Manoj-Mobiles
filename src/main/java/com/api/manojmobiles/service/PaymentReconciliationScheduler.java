package com.api.manojmobiles.service;

import com.api.manojmobiles.entity.Order;
import com.api.manojmobiles.entity.enums.OrderStatus;
import com.api.manojmobiles.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Periodically reconciles stale unpaid online orders and pending Pine Labs refunds
 * so abandoned checkouts release blocked inventory and missed webhooks still settle cleanly.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentReconciliationScheduler {

    private final OrderRepository orderRepository;
    private final PineLabsPaymentService pineLabsPaymentService;

    @Value("${app.payment.pending-expiry-minutes:30}")
    private int pendingExpiryMinutes;

    @Scheduled(fixedDelayString = "${app.payment.reconcile-interval-ms:300000}", initialDelay = 60000)
    public void reconcilePaymentsAndRefunds() {
        LocalDateTime cutoff = LocalDateTime.now().minusMinutes(Math.max(5, pendingExpiryMinutes));
        List<Order> stalePlacedOrders = orderRepository.findByOrderStatusAndPlacedAtBefore(OrderStatus.PLACED, cutoff);

        for (Order order : stalePlacedOrders) {
            try {
                pineLabsPaymentService.expirePendingOrderIfUnpaid(order.getId());
            } catch (Exception ex) {
                log.warn("Error reconciling pending order {}: {}", order.getOrderNumber(), ex.getMessage());
            }
        }

        try {
            pineLabsPaymentService.syncAllPendingRefunds();
        } catch (Exception ex) {
            log.warn("Error syncing pending Pine Labs refunds: {}", ex.getMessage());
        }
    }
}
