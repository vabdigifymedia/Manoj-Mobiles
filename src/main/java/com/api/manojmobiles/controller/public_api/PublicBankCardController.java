package com.api.manojmobiles.controller.public_api;

import com.api.manojmobiles.dto.ApiResponse;
import com.api.manojmobiles.dto.bankcard.BankCardResponseDTO;
import com.api.manojmobiles.dto.bankcard.CartOfferResponseDTO;
import com.api.manojmobiles.dto.bankcard.CartOffersRequestDTO;
import com.api.manojmobiles.service.BankCardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/public/bank-cards")
@RequiredArgsConstructor
@Tag(name = "Bank Cards (Public)")
public class PublicBankCardController {

    private final BankCardService bankCardService;

    @GetMapping
    @Operation(summary = "List active bank cards ordered by displayOrder")
    public ResponseEntity<ApiResponse<List<BankCardResponseDTO>>> getActiveBankCards() {
        return ResponseEntity.ok(ApiResponse.success(
                "Bank cards fetched successfully",
                bankCardService.getActiveBankCards()));
    }

    @PostMapping("/cart-offers")
    @Operation(summary = "Compute eligible bank card discounts for cart items")
    public ResponseEntity<ApiResponse<List<CartOfferResponseDTO>>> getCartOffers(
            @Valid @RequestBody CartOffersRequestDTO request) {
        return ResponseEntity.ok(ApiResponse.success(
                "Cart card offers calculated successfully",
                bankCardService.calculateCartOffers(request)));
    }
}
