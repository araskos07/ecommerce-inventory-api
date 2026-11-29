package com.araskos.ecommerce.address;

import com.araskos.ecommerce.address.dto.AddressRequest;
import com.araskos.ecommerce.address.dto.AddressResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/customers/{userId}/addresses")
@PreAuthorize("hasAuthority('CUSTOMERS_VIEW')")
@RequiredArgsConstructor
public class AddressController {

    private final AddressService addressService;

    @GetMapping
    public List<AddressResponse> getAll(@PathVariable Long userId) {
        return addressService.getAll(userId);
    }

    @PreAuthorize("hasAuthority('CUSTOMERS_MANAGE')")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AddressResponse create(@PathVariable Long userId, @Valid @RequestBody AddressRequest request) {
        return addressService.create(userId, request);
    }

    @PreAuthorize("hasAuthority('CUSTOMERS_MANAGE')")
    @PutMapping("/{addressId}")
    public AddressResponse update(@PathVariable Long userId, @PathVariable Long addressId,
                                  @Valid @RequestBody AddressRequest request) {
        return addressService.update(userId, addressId, request);
    }

    @PreAuthorize("hasAuthority('CUSTOMERS_MANAGE')")
    @DeleteMapping("/{addressId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long userId, @PathVariable Long addressId) {
        addressService.delete(userId, addressId);
    }
}
