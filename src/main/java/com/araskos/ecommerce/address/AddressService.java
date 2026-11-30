package com.araskos.ecommerce.address;

import com.araskos.ecommerce.address.dto.AddressRequest;
import com.araskos.ecommerce.address.dto.AddressResponse;
import com.araskos.ecommerce.common.ResourceNotFoundException;
import com.araskos.ecommerce.user.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class AddressService {

    private final AddressRepository addressRepository;
    private final UserService userService;
    private final com.araskos.ecommerce.audit.AuditService auditService;

    @Transactional(readOnly = true)
    public List<AddressResponse> getAll(Long userId) {
        userService.findCustomer(userId);
        return addressRepository.findAllByUserIdAndDeletedAtIsNullOrderByIdAsc(userId).stream()
                .map(AddressResponse::from)
                .toList();
    }

    @Transactional
    public AddressResponse create(Long userId, AddressRequest request) {
        Address address = new Address();
        address.setUser(userService.findCustomer(userId));
        apply(address, request);
        addressRepository.save(address);
        auditService.record("address.create", "Address", address.getId(), "Added address for customer #" + userId);
        return AddressResponse.from(address);
    }

    @Transactional
    public AddressResponse update(Long userId, Long addressId, AddressRequest request) {
        Address address = findActive(userId, addressId);
        apply(address, request);
        auditService.record("address.update", "Address", addressId, "Updated address for customer #" + userId);
        return AddressResponse.from(address);
    }

    @Transactional
    public void delete(Long userId, Long addressId) {
        findActive(userId, addressId).markDeleted();
        auditService.record("address.delete", "Address", addressId, "Removed address for customer #" + userId);
    }

    public Address findActive(Long userId, Long addressId) {
        userService.findCustomer(userId);
        return addressRepository.findByIdAndUserIdAndDeletedAtIsNull(addressId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Address not found: " + addressId));
    }

    private void apply(Address address, AddressRequest request) {
        address.setTitle(request.title().trim());
        address.setAddressLine(request.addressLine().trim());
        address.setDistrict(request.district());
        address.setCity(request.city().trim());
        address.setPostalCode(request.postalCode());
        address.setCountry(request.country().trim());
    }
}
