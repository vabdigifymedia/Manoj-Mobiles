package com.api.manojmobiles.repository;

import com.api.manojmobiles.entity.ProductProtectionPlan;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProductProtectionPlanRepository extends JpaRepository<ProductProtectionPlan, UUID> {

    List<ProductProtectionPlan> findByProductIdAndIsActiveTrueAndProtectionPlanIsActiveTrueOrderByProtectionPlanDisplayOrderAscProtectionPlanNameAsc(
            UUID productId);

    Optional<ProductProtectionPlan> findByVariantIdAndProtectionPlanIdAndIsActiveTrueAndProtectionPlanIsActiveTrue(
            UUID variantId, UUID protectionPlanId);

    Optional<ProductProtectionPlan> findByProductIdAndVariantIsNullAndProtectionPlanIdAndIsActiveTrueAndProtectionPlanIsActiveTrue(
            UUID productId, UUID protectionPlanId);

    @Modifying
    @Query("DELETE FROM ProductProtectionPlan ppp WHERE ppp.product.id = :productId")
    void deleteByProductId(@Param("productId") UUID productId);

    @Modifying
    @Query("DELETE FROM ProductProtectionPlan ppp WHERE ppp.protectionPlan.id = :protectionPlanId")
    void deleteByProtectionPlanId(@Param("protectionPlanId") UUID protectionPlanId);
}
