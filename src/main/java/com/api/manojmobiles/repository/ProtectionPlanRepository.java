package com.api.manojmobiles.repository;

import com.api.manojmobiles.entity.ProtectionPlan;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface ProtectionPlanRepository extends JpaRepository<ProtectionPlan, UUID> {

    List<ProtectionPlan> findAllByOrderByDisplayOrderAscNameAsc();

    List<ProtectionPlan> findByIsActiveTrueOrderByDisplayOrderAscNameAsc();

    boolean existsByNameIgnoreCase(String name);

    boolean existsByNameIgnoreCaseAndIdNot(String name, UUID id);
}
