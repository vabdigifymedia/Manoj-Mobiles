package com.api.manojmobiles.repository;

import com.api.manojmobiles.entity.ProductCardDiscount;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProductCardDiscountRepository extends JpaRepository<ProductCardDiscount, UUID> {

    List<ProductCardDiscount> findByProductIdOrderByBankCardDisplayOrderAscBankCardNameAsc(UUID productId);

    List<ProductCardDiscount> findByProductIdAndIsActiveTrueAndBankCardIsActiveTrueOrderByBankCardDisplayOrderAscBankCardNameAsc(UUID productId);

    List<ProductCardDiscount> findByProductIdInAndIsActiveTrueAndBankCardIsActiveTrue(Collection<UUID> productIds);

    List<ProductCardDiscount> findByBankCardIdAndProductIdInAndIsActiveTrue(UUID bankCardId, Collection<UUID> productIds);

    Optional<ProductCardDiscount> findByProductIdAndBankCardId(UUID productId, UUID bankCardId);

    @Modifying
    @Query("DELETE FROM ProductCardDiscount pcd WHERE pcd.product.id = :productId")
    void deleteByProductId(@Param("productId") UUID productId);

    @Modifying
    @Query("DELETE FROM ProductCardDiscount pcd WHERE pcd.bankCard.id = :bankCardId")
    void deleteByBankCardId(@Param("bankCardId") UUID bankCardId);
}
