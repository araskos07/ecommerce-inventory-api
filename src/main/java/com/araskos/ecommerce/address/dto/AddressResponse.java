package com.araskos.ecommerce.address.dto;

import com.araskos.ecommerce.address.Address;

public record AddressResponse(
        Long id,
        Long userId,
        String title,
        String addressLine,
        String district,
        String city,
        String postalCode,
        String country
) {
    public static AddressResponse from(Address a) {
        return new AddressResponse(a.getId(), a.getUser().getId(), a.getTitle(), a.getAddressLine(),
                a.getDistrict(), a.getCity(), a.getPostalCode(), a.getCountry());
    }
}
