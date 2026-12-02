package com.api.manojmobiles.controller.admin_api;

import com.api.manojmobiles.dto.ApiResponse;
import com.api.manojmobiles.dto.protection.ProtectionPlanRequestDTO;
import com.api.manojmobiles.dto.protection.ProtectionPlanResponseDTO;
import com.api.manojmobiles.service.ProtectionPlanService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin/protection-plans")
@RequiredArgsConstructor
@Tag(name = "Protection Plans (Admin)")
@PreAuthorize("hasRole('ADMIN')")
public class AdminProtectionPlanController {

    private final ProtectionPlanService protectionPlanService;

    @GetMapping
    @Operation(summary = "List all device protection and extended warranty plans")
    public ResponseEntity<ApiResponse<List<ProtectionPlanResponseDTO>>> getAllPlans() {
        return ResponseEntity.ok(ApiResponse.success(
                "Protection plans fetched successfully",
                protectionPlanService.getAllProtectionPlansForAdmin()));
    }

    @PostMapping
    @Operation(summary = "Create a new protection plan template")
    public ResponseEntity<ApiResponse<ProtectionPlanResponseDTO>> createPlan(
            @Valid @RequestBody ProtectionPlanRequestDTO request) {
        ProtectionPlanResponseDTO created = protectionPlanService.createProtectionPlan(request);
        return new ResponseEntity<>(
                ApiResponse.success("Protection plan created successfully", created),
                HttpStatus.CREATED);
    }

    @PutMapping("/{id}")
    @Operation(summary = "Update a protection plan template")
    public ResponseEntity<ApiResponse<ProtectionPlanResponseDTO>> updatePlan(
            @PathVariable UUID id,
            @Valid @RequestBody ProtectionPlanRequestDTO request) {
        return ResponseEntity.ok(ApiResponse.success(
                "Protection plan updated successfully",
                protectionPlanService.updateProtectionPlan(id, request)));
    }

    @PatchMapping("/{id}/toggle-status")
    @Operation(summary = "Toggle active status of a protection plan")
    public ResponseEntity<ApiResponse<ProtectionPlanResponseDTO>> toggleStatus(@PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.success(
                "Protection plan status updated successfully",
                protectionPlanService.toggleProtectionPlanStatus(id)));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Delete a protection plan template and its product rules")
    public ResponseEntity<ApiResponse<Void>> deletePlan(@PathVariable UUID id) {
        protectionPlanService.deleteProtectionPlan(id);
        return ResponseEntity.ok(ApiResponse.success("Protection plan deleted successfully", null));
    }
}
