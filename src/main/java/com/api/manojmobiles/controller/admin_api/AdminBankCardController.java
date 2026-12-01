package com.api.manojmobiles.controller.admin_api;

import com.api.manojmobiles.dto.ApiResponse;
import com.api.manojmobiles.dto.bankcard.BankCardRequestDTO;
import com.api.manojmobiles.dto.bankcard.BankCardResponseDTO;
import com.api.manojmobiles.service.BankCardService;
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
@RequestMapping("/api/admin/bank-cards")
@RequiredArgsConstructor
@Tag(name = "Bank Cards (Admin)")
@PreAuthorize("hasRole('ADMIN')")
public class AdminBankCardController {

    private final BankCardService bankCardService;

    @GetMapping
    @Operation(summary = "List all bank cards for admin")
    public ResponseEntity<ApiResponse<List<BankCardResponseDTO>>> getAllBankCards() {
        return ResponseEntity.ok(ApiResponse.success(
                "Bank cards fetched successfully",
                bankCardService.getAllBankCardsForAdmin()));
    }

    @PostMapping
    @Operation(summary = "Create a new bank card")
    public ResponseEntity<ApiResponse<BankCardResponseDTO>> createBankCard(
            @Valid @RequestBody BankCardRequestDTO request) {
        BankCardResponseDTO created = bankCardService.createBankCard(request);
        return new ResponseEntity<>(ApiResponse.success("Bank card created successfully", created), HttpStatus.CREATED);
    }

    @PutMapping("/{id}")
    @Operation(summary = "Update a bank card")
    public ResponseEntity<ApiResponse<BankCardResponseDTO>> updateBankCard(
            @PathVariable UUID id,
            @Valid @RequestBody BankCardRequestDTO request) {
        return ResponseEntity.ok(ApiResponse.success(
                "Bank card updated successfully",
                bankCardService.updateBankCard(id, request)));
    }

    @PatchMapping("/{id}/toggle-status")
    @Operation(summary = "Toggle active status of a bank card")
    public ResponseEntity<ApiResponse<BankCardResponseDTO>> toggleStatus(@PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.success(
                "Bank card status updated successfully",
                bankCardService.toggleBankCardStatus(id)));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Delete a bank card and its product discount rules")
    public ResponseEntity<ApiResponse<Void>> deleteBankCard(@PathVariable UUID id) {
        bankCardService.deleteBankCard(id);
        return ResponseEntity.ok(ApiResponse.success("Bank card deleted successfully", null));
    }
}
