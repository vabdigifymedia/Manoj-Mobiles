package com.api.manojmobiles.repository;

import com.api.manojmobiles.entity.Payment;
import com.api.manojmobiles.entity.enums.PaymentStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface PaymentRepository extends JpaRepository<Payment, UUID> {
    Optional<Payment> findByOrderId(UUID orderId);
    Optional<Payment> findByTxnId(String txnId);
    Optional<Payment> findByPgTransactionId(String pgTransactionId);
    Optional<Payment> findByMerchantOrderReference(String merchantOrderReference);
    Optional<Payment> findByRefundId(String refundId);
    List<Payment> findByStatus(PaymentStatus status);
}