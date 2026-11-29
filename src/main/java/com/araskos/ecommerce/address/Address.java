package com.araskos.ecommerce.address;

import com.araskos.ecommerce.common.BaseEntity;
import com.araskos.ecommerce.user.User;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "addresses")
public class Address extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    // A friendly name for the address, e.g. "Home" or "Office"
    @Column(nullable = false, length = 50)
    private String title;

    @Column(name = "address_line", nullable = false, length = 255)
    private String addressLine;

    @Column(length = 80)
    private String district;

    @Column(nullable = false, length = 80)
    private String city;

    @Column(name = "postal_code", length = 15)
    private String postalCode;

    @Column(nullable = false, length = 60)
    private String country;
}
