package com.api.manojmobiles.service;

import com.api.manojmobiles.dto.address.AddressRequestDTO;
import com.api.manojmobiles.dto.address.AddressResponseDTO;
import com.api.manojmobiles.entity.Address;
import com.api.manojmobiles.entity.User;
import com.api.manojmobiles.exception.BadRequestException;
import com.api.manojmobiles.exception.ResourceNotFoundException;
import com.api.manojmobiles.repository.AddressRepository;
import com.api.manojmobiles.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AddressService {

    private final AddressRepository addressRepository;
    private final UserRepository userRepository;

    private static final int MAX_ADDRESSES_PER_USER = 10;

    @Transactional(readOnly = true)
    public org.springframework.data.domain.Page<AddressResponseDTO> getUserAddresses(String identifier,
            org.springframework.data.domain.Pageable pageable) {
        User user = getUserByEmailOrPhone(identifier);
        return addressRepository.findByUserId(user.getId(), pageable)
                .map(this::mapToDTO);
    }

    @Transactional(readOnly = true)
    public AddressResponseDTO getAddressById(UUID addressId, String identifier) {
        User user = getUserByEmailOrPhone(identifier);
        Address address = getAddressAndVerifyOwnership(addressId, user.getId());
        return mapToDTO(address);
    }

    @Transactional
    public AddressResponseDTO createAddress(String identifier, AddressRequestDTO request) {
        User user = getUserByEmailOrPhone(identifier);

        List<Address> existingAddresses = addressRepository.findByUserId(user.getId());
        if (existingAddresses.size() >= MAX_ADDRESSES_PER_USER) {
            throw new BadRequestException("You can only have up to " + MAX_ADDRESSES_PER_USER + " addresses.");
        }

        boolean isFirstAddress = existingAddresses.isEmpty();
        boolean isDefault = request.getIsDefault() != null ? request.getIsDefault() : isFirstAddress;

        if (isDefault && !isFirstAddress) {
            resetDefaultAddress(user.getId());
        }

        String recipientName = resolveRecipientName(request.getRecipientName(), user);
        String phone = resolveAddressPhone(request.getPhone(), user);

        Address address = Address.builder()
                .user(user)
                .label(request.getLabel())
                .recipientName(recipientName)
                .phone(phone)
                .landmark(cleanOptionalText(request.getLandmark()))
                .addressLine(request.getAddressLine())
                .city(request.getCity())
                .state(request.getState())
                .pincode(request.getPincode())
                .lat(request.getEffectiveLat())
                .lng(request.getEffectiveLng())
                .isDefault(isDefault)
                .build();

        Address savedAddress = addressRepository.save(address);
        return mapToDTO(savedAddress);
    }

    @Transactional
    public AddressResponseDTO updateAddress(UUID addressId, String identifier, AddressRequestDTO request) {
        User user = getUserByEmailOrPhone(identifier);
        Address address = getAddressAndVerifyOwnership(addressId, user.getId());

        boolean newIsDefault = request.getIsDefault() != null ? request.getIsDefault() : address.getIsDefault();

        if (newIsDefault && !address.getIsDefault()) {
            resetDefaultAddress(user.getId());
        }

        address.setLabel(request.getLabel());
        address.setRecipientName(resolveRecipientName(request.getRecipientName(), user));
        address.setPhone(resolveAddressPhone(request.getPhone(), user));
        address.setLandmark(cleanOptionalText(request.getLandmark()));
        address.setAddressLine(request.getAddressLine());
        address.setCity(request.getCity());
        address.setState(request.getState());
        address.setPincode(request.getPincode());
        address.setLat(request.getEffectiveLat());
        address.setLng(request.getEffectiveLng());

        // If it's the only address, it must remain default
        List<Address> existingAddresses = addressRepository.findByUserId(user.getId());
        if (existingAddresses.size() == 1) {
            address.setIsDefault(true);
        } else {
            address.setIsDefault(newIsDefault);
        }

        Address updatedAddress = addressRepository.save(address);
        return mapToDTO(updatedAddress);
    }

    @Transactional
    public void deleteAddress(UUID addressId, String identifier) {
        User user = getUserByEmailOrPhone(identifier);
        Address address = getAddressAndVerifyOwnership(addressId, user.getId());

        addressRepository.delete(address);

        // If we deleted the default address, make another one default if it exists
        if (address.getIsDefault()) {
            List<Address> remainingAddresses = addressRepository.findByUserId(user.getId());
            if (!remainingAddresses.isEmpty()) {
                Address newDefault = remainingAddresses.get(0);
                newDefault.setIsDefault(true);
                addressRepository.save(newDefault);
            }
        }
    }

    private User getUserByEmailOrPhone(String identifier) {
        return userRepository.findByEmail(identifier)
                .orElseGet(() -> userRepository.findByPhone(identifier)
                        .orElseThrow(() -> new ResourceNotFoundException("User not found")));
    }

    private Address getAddressAndVerifyOwnership(UUID addressId, UUID userId) {
        Address address = addressRepository.findById(addressId)
                .orElseThrow(() -> new ResourceNotFoundException("Address not found"));
        if (!address.getUser().getId().equals(userId)) {
            throw new BadRequestException("You do not have permission to access this address");
        }
        return address;
    }

    private void resetDefaultAddress(UUID userId) {
        addressRepository.findByUserIdAndIsDefaultTrue(userId).ifPresent(oldDefault -> {
            oldDefault.setIsDefault(false);
            addressRepository.save(oldDefault);
        });
    }

    private String resolveRecipientName(String requestedName, User user) {
        if (requestedName != null && !requestedName.isBlank()) {
            return requestedName.trim();
        }
        return user != null && user.getName() != null ? user.getName().trim() : null;
    }

    private String resolveAddressPhone(String requestedPhone, User user) {
        if (requestedPhone != null && !requestedPhone.isBlank()) {
            String digits = requestedPhone.replaceAll("[^0-9]", "");
            if (digits.length() > 10) {
                digits = digits.substring(digits.length() - 10);
            }
            if (digits.length() != 10) {
                throw new BadRequestException("Address phone number must be 10 digits");
            }
            return digits;
        }
        return user != null ? user.getPhone() : null;
    }

    private String cleanOptionalText(String value) {
        return (value != null && !value.isBlank()) ? value.trim() : null;
    }

    private AddressResponseDTO mapToDTO(Address address) {
        Double effectiveLat = address.getLat() != null ? address.getLat() : address.getLatitude();
        Double effectiveLng = address.getLng() != null ? address.getLng() : address.getLongitude();
        User owner = address.getUser();
        String effectiveName = (address.getRecipientName() != null && !address.getRecipientName().isBlank())
                ? address.getRecipientName()
                : (owner != null ? owner.getName() : null);
        String effectivePhone = (address.getPhone() != null && !address.getPhone().isBlank())
                ? address.getPhone()
                : (owner != null ? owner.getPhone() : null);
        return AddressResponseDTO.builder()
                .id(address.getId())
                .label(address.getLabel())
                .recipientName(effectiveName)
                .phone(effectivePhone)
                .landmark(address.getLandmark())
                .addressLine(address.getAddressLine())
                .city(address.getCity())
                .state(address.getState())
                .pincode(address.getPincode())
                .lat(effectiveLat)
                .lng(effectiveLng)
                .latitude(effectiveLat)
                .longitude(effectiveLng)
                .isDefault(address.getIsDefault())
                .build();
    }
}
