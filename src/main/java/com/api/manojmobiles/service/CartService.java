package com.api.manojmobiles.service;

import com.api.manojmobiles.dto.cart.AddToCartRequestDTO;
import com.api.manojmobiles.dto.cart.CartItemResponseDTO;
import com.api.manojmobiles.dto.cart.CartResponseDTO;
import com.api.manojmobiles.dto.cart.UpdateCartItemRequestDTO;
import com.api.manojmobiles.dto.protection.UpdateCartItemProtectionPlanRequestDTO;
import com.api.manojmobiles.entity.Cart;
import com.api.manojmobiles.entity.CartItem;
import com.api.manojmobiles.entity.ProductVariant;
import com.api.manojmobiles.entity.User;
import com.api.manojmobiles.entity.enums.ProductStatus;
import com.api.manojmobiles.exception.BadRequestException;
import com.api.manojmobiles.exception.ResourceNotFoundException;
import com.api.manojmobiles.repository.CartItemRepository;
import com.api.manojmobiles.repository.CartRepository;
import com.api.manojmobiles.repository.ProductVariantRepository;
import com.api.manojmobiles.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CartService {

    private final CartRepository cartRepository;
    private final CartItemRepository cartItemRepository;
    private final ProductVariantRepository productVariantRepository;
    private final UserRepository userRepository;
    private final ProtectionPlanService protectionPlanService;

    @Value("${app.cart.max-qty-per-item:5}")
    private int maxQtyPerItem;

    @Transactional
    public CartResponseDTO getCart(String username, String guestId) {
        Cart cart = getOrCreateCart(username, guestId);
        return mapToCartResponseDTO(cart);
    }

    private Cart getOrCreateCart(String username, String guestId) {
        if (username != null) {
            User user = userRepository.findByEmail(username)
                    .orElseGet(() -> userRepository.findByPhone(username)
                            .orElseThrow(() -> new ResourceNotFoundException("User not found")));

            return cartRepository.findByUserId(user.getId()).orElseGet(() -> {
                Cart newCart = Cart.builder()
                        .user(user)
                        .createdAt(LocalDateTime.now())
                        .updatedAt(LocalDateTime.now())
                        .build();
                return cartRepository.save(newCart);
            });
        } else if (guestId != null && !guestId.trim().isEmpty()) {
            return cartRepository.findByGuestId(guestId).orElseGet(() -> {
                Cart newCart = Cart.builder()
                        .guestId(guestId)
                        .createdAt(LocalDateTime.now())
                        .updatedAt(LocalDateTime.now())
                        .build();
                return cartRepository.save(newCart);
            });
        } else {
            throw new BadRequestException("Either authentication or Guest ID is required");
        }
    }

    @Transactional
    public CartResponseDTO addToCart(String username, String guestId, AddToCartRequestDTO request) {
        Cart cart = getOrCreateCart(username, guestId);

        ProductVariant variant = productVariantRepository.findById(request.getVariantId())
                .orElseThrow(() -> new ResourceNotFoundException("Product variant not found"));

        if (variant.getProduct().getStatus() != ProductStatus.ACTIVE) {
            throw new BadRequestException("Product is currently unavailable");
        }

        int requestedQty = request.getQty();
        UUID requestedPlanId = request.getProtectionPlanId();

        ProtectionPlanService.ResolvedProtectionPlan resolvedPlan = requestedPlanId != null
                ? protectionPlanService.resolveProtectionPlanForVariant(
                        variant.getProduct().getId(), variant.getId(), requestedPlanId, variant.getSellingPrice())
                : null;

        Optional<CartItem> existingItemOpt = requestedPlanId != null
                ? cartItemRepository.findByCartIdAndVariantIdAndProtectionPlanId(cart.getId(), variant.getId(), requestedPlanId)
                : cartItemRepository.findByCartIdAndVariantIdAndProtectionPlanIdIsNull(cart.getId(), variant.getId());

        CartItem cartItem;
        int newTotalQty = requestedQty;

        if (existingItemOpt.isPresent()) {
            cartItem = existingItemOpt.get();
            newTotalQty = cartItem.getQty() + requestedQty;
        } else {
            cartItem = CartItem.builder()
                    .cart(cart)
                    .variant(variant)
                    .priceAtAdd(variant.getSellingPrice())
                    .build();
        }

        applyProtectionPlanSnapshot(cartItem, resolvedPlan);

        // Check limits
        validateQuantityLimits(newTotalQty, variant);

        cartItem.setQty(newTotalQty);
        cartItemRepository.save(cartItem);
        
        cart.setUpdatedAt(LocalDateTime.now());
        cartRepository.save(cart);

        return mapToCartResponseDTO(cart);
    }

    @Transactional
    public CartResponseDTO updateItemProtectionPlan(
            String username,
            String guestId,
            UUID itemId,
            UpdateCartItemProtectionPlanRequestDTO request) {
        CartItem cartItem = cartItemRepository.findById(itemId)
                .orElseThrow(() -> new ResourceNotFoundException("Cart item not found"));

        verifyCartOwnership(username, guestId, cartItem.getCart());

        ProductVariant variant = cartItem.getVariant();
        Cart cart = cartItem.getCart();
        UUID targetPlanId = request != null ? request.getProtectionPlanId() : null;

        ProtectionPlanService.ResolvedProtectionPlan resolvedPlan = targetPlanId != null
                ? protectionPlanService.resolveProtectionPlanForVariant(
                        variant.getProduct().getId(), variant.getId(), targetPlanId, variant.getSellingPrice())
                : null;

        Optional<CartItem> matchingExistingOpt = targetPlanId != null
                ? cartItemRepository.findByCartIdAndVariantIdAndProtectionPlanId(cart.getId(), variant.getId(), targetPlanId)
                : cartItemRepository.findByCartIdAndVariantIdAndProtectionPlanIdIsNull(cart.getId(), variant.getId());

        if (matchingExistingOpt.isPresent() && !matchingExistingOpt.get().getId().equals(cartItem.getId())) {
            CartItem targetItem = matchingExistingOpt.get();
            int combinedQty = targetItem.getQty() + cartItem.getQty();
            validateQuantityLimits(combinedQty, variant);
            targetItem.setQty(combinedQty);
            applyProtectionPlanSnapshot(targetItem, resolvedPlan);
            cartItemRepository.save(targetItem);
            cartItemRepository.delete(cartItem);
        } else {
            applyProtectionPlanSnapshot(cartItem, resolvedPlan);
            cartItemRepository.save(cartItem);
        }

        cart.setUpdatedAt(LocalDateTime.now());
        cartRepository.save(cart);
        Cart refreshedCart = cartRepository.findById(cart.getId()).orElse(cart);
        return mapToCartResponseDTO(refreshedCart);
    }

    private void applyProtectionPlanSnapshot(
            CartItem cartItem, ProtectionPlanService.ResolvedProtectionPlan resolvedPlan) {
        if (resolvedPlan == null) {
            cartItem.setProtectionPlanId(null);
            cartItem.setProtectionPlanName(null);
            cartItem.setProtectionPlanProvider(null);
            cartItem.setProtectionPlanTenure(null);
            cartItem.setProtectionPlanPrice(null);
        } else {
            cartItem.setProtectionPlanId(resolvedPlan.protectionPlanId());
            cartItem.setProtectionPlanName(resolvedPlan.protectionPlanName());
            cartItem.setProtectionPlanProvider(resolvedPlan.protectionPlanProvider());
            cartItem.setProtectionPlanTenure(resolvedPlan.protectionPlanTenure());
            cartItem.setProtectionPlanPrice(resolvedPlan.protectionPlanPrice());
        }
    }

    @Transactional
    public CartResponseDTO updateItemQuantity(String username, String guestId, UUID itemId, UpdateCartItemRequestDTO request) {
        CartItem cartItem = cartItemRepository.findById(itemId)
                .orElseThrow(() -> new ResourceNotFoundException("Cart item not found"));

        verifyCartOwnership(username, guestId, cartItem.getCart());

        ProductVariant variant = cartItem.getVariant();
        int requestedQty = request.getQty();

        validateQuantityLimits(requestedQty, variant);

        cartItem.setQty(requestedQty);
        cartItemRepository.save(cartItem);

        Cart cart = cartItem.getCart();
        cart.setUpdatedAt(LocalDateTime.now());
        cartRepository.save(cart);

        return mapToCartResponseDTO(cart);
    }

    @Transactional
    public CartResponseDTO removeItem(String username, String guestId, UUID itemId) {
        CartItem cartItem = cartItemRepository.findById(itemId)
                .orElseThrow(() -> new ResourceNotFoundException("Cart item not found"));

        verifyCartOwnership(username, guestId, cartItem.getCart());

        Cart cart = cartItem.getCart();
        cartItemRepository.delete(cartItem);
        
        cart.setUpdatedAt(LocalDateTime.now());
        cartRepository.save(cart);

        // Fetch refreshed cart (as delete might not be flushed immediately before mapping)
        Cart updatedCart = cartRepository.findById(cart.getId()).orElseThrow();
        return mapToCartResponseDTO(updatedCart);
    }

    @Transactional
    public void clearCart(UUID cartId) {
        cartItemRepository.deleteByCartId(cartId);
        Cart cart = cartRepository.findById(cartId)
                .orElseThrow(() -> new ResourceNotFoundException("Cart not found"));
        cart.setUpdatedAt(LocalDateTime.now());
        cartRepository.save(cart);
    }

    @Transactional
    public void mergeGuestCart(String username, String guestId) {
        if (username == null || guestId == null || guestId.trim().isEmpty()) {
            return; // Nothing to merge
        }

        Optional<Cart> guestCartOpt = cartRepository.findByGuestId(guestId);
        if (guestCartOpt.isEmpty()) {
            return; // No guest cart to merge
        }
        Cart guestCart = guestCartOpt.get();
        if (guestCart.getItems() == null || guestCart.getItems().isEmpty()) {
            // Delete empty guest cart
            cartRepository.delete(guestCart);
            return;
        }

        User user = userRepository.findByEmail(username)
                .orElseGet(() -> userRepository.findByPhone(username)
                        .orElseThrow(() -> new ResourceNotFoundException("User not found")));

        Optional<Cart> userCartOpt = cartRepository.findByUserId(user.getId());

        if (userCartOpt.isEmpty()) {
            // User doesn't have a cart, just assign the guest cart to the user
            guestCart.setUser(user);
            guestCart.setGuestId(null);
            guestCart.setUpdatedAt(LocalDateTime.now());
            cartRepository.save(guestCart);
        } else {
            // User already has a cart, merge items
            Cart userCart = userCartOpt.get();
            List<CartItem> userItems = userCart.getItems() != null ? userCart.getItems() : new ArrayList<>();

            for (CartItem guestItem : guestCart.getItems()) {
                Optional<CartItem> existingUserItemOpt = userItems.stream()
                        .filter(i -> i.getVariant().getId().equals(guestItem.getVariant().getId())
                                && Objects.equals(i.getProtectionPlanId(), guestItem.getProtectionPlanId()))
                        .findFirst();

                if (existingUserItemOpt.isPresent()) {
                    CartItem userItem = existingUserItemOpt.get();
                    int newQty = userItem.getQty() + guestItem.getQty();
                    // apply limit capping without failing the whole merge process
                    if (newQty > maxQtyPerItem) {
                        newQty = maxQtyPerItem;
                    }
                    if (newQty > userItem.getVariant().getStockQty()) {
                        newQty = userItem.getVariant().getStockQty();
                    }
                    userItem.setQty(newQty);
                    cartItemRepository.save(userItem);
                } else {
                    guestItem.setCart(userCart);
                    cartItemRepository.save(guestItem);
                }
            }
            
            // Delete guest cart
            cartRepository.delete(guestCart);
            
            userCart.setUpdatedAt(LocalDateTime.now());
            cartRepository.save(userCart);
        }
    }

    private void verifyCartOwnership(String username, String guestId, Cart cart) {
        if (username != null) {
            User user = userRepository.findByEmail(username)
                    .orElseGet(() -> userRepository.findByPhone(username)
                            .orElseThrow(() -> new ResourceNotFoundException("User not found")));
            if (cart.getUser() == null || !cart.getUser().getId().equals(user.getId())) {
                throw new AccessDeniedException("Access Denied: You do not own this cart");
            }
        } else if (guestId != null) {
            if (!guestId.equals(cart.getGuestId())) {
                throw new AccessDeniedException("Access Denied: You do not own this cart");
            }
        } else {
            throw new AccessDeniedException("Access Denied");
        }
    }

    private void validateQuantityLimits(int requestedQty, ProductVariant variant) {
        if (requestedQty > maxQtyPerItem) {
            throw new BadRequestException("Max " + maxQtyPerItem + " units allowed per item");
        }
        if (requestedQty > variant.getStockQty()) {
            throw new BadRequestException("Only " + variant.getStockQty() + " units available");
        }
    }

    private CartResponseDTO mapToCartResponseDTO(Cart cart) {
        BigDecimal cartTotal = BigDecimal.ZERO;
        List<CartItemResponseDTO> itemDTOs = new ArrayList<>();
        
        // Items might be null if just created
        List<CartItem> items = cart.getItems() != null ? cart.getItems() : new ArrayList<>();

        for (CartItem item : items) {
            ProductVariant variant = item.getVariant();
            boolean isAvailable = variant.getProduct().getStatus() == ProductStatus.ACTIVE;
            BigDecimal currentPrice = variant.getSellingPrice();
            BigDecimal qtyBd = BigDecimal.valueOf(item.getQty());
            BigDecimal deviceSubtotal = currentPrice.multiply(qtyBd);
            BigDecimal protectionUnitPrice = item.getProtectionPlanPrice();
            BigDecimal protectionSubtotal = protectionUnitPrice != null
                    ? protectionUnitPrice.multiply(qtyBd)
                    : BigDecimal.ZERO;

            // Include protection plan total inside item subtotal and cart total
            BigDecimal subtotal = deviceSubtotal.add(protectionSubtotal);
            
            String stockStatus;
            if (variant.getStockQty() == 0) {
                stockStatus = "Out of stock";
                isAvailable = false;
            } else if (variant.getStockQty() <= 5) {
                stockStatus = "Only " + variant.getStockQty() + " left";
            } else {
                stockStatus = "In stock";
            }

            if (isAvailable) {
                cartTotal = cartTotal.add(subtotal);
            }

            itemDTOs.add(CartItemResponseDTO.builder()
                    .id(item.getId())
                    .variantId(variant.getId())
                    .variantName(variant.getVariantName())
                    .productName(variant.getProduct().getName())
                    .sku(variant.getSku())
                    .primaryImage(variant.getImages() != null && !variant.getImages().isEmpty() ? variant.getImages().get(0).getUrl() : null)
                    .qty(item.getQty())
                    .priceAtAdd(item.getPriceAtAdd())
                    .currentPrice(currentPrice)
                    .subtotal(subtotal)
                    .stockStatus(stockStatus)
                    .isAvailable(isAvailable)
                    .protectionPlanId(item.getProtectionPlanId())
                    .protectionPlanName(item.getProtectionPlanName())
                    .protectionPlanProvider(item.getProtectionPlanProvider())
                    .protectionPlanTenure(item.getProtectionPlanTenure())
                    .protectionPlanPrice(protectionUnitPrice)
                    .build());
        }

        return CartResponseDTO.builder()
                .id(cart.getId())
                .cartTotal(cartTotal)
                .items(itemDTOs)
                .build();
    }
}
