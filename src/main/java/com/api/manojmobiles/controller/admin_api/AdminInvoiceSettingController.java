package com.api.manojmobiles.controller.admin_api;

import com.api.manojmobiles.dto.ApiResponse;
import com.api.manojmobiles.dto.invoice.InvoiceSettingRequestDTO;
import com.api.manojmobiles.dto.invoice.InvoiceSettingResponseDTO;
import com.api.manojmobiles.service.InvoiceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/invoice-settings")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Invoice Settings (Admin)")
public class AdminInvoiceSettingController {

    private final InvoiceService invoiceService;

    @GetMapping
    @Operation(summary = "Get GST invoice settings")
    public ResponseEntity<ApiResponse<InvoiceSettingResponseDTO>> getInvoiceSettings() {
        return ResponseEntity.ok(ApiResponse.success(
                "Invoice settings fetched successfully",
                invoiceService.getInvoiceSettings()));
    }

    @PutMapping
    @Operation(summary = "Update GST invoice settings")
    public ResponseEntity<ApiResponse<InvoiceSettingResponseDTO>> updateInvoiceSettings(
            @Valid @RequestBody InvoiceSettingRequestDTO request) {
        return ResponseEntity.ok(ApiResponse.success(
                "Invoice settings updated successfully",
                invoiceService.updateInvoiceSettings(request)));
    }
}
