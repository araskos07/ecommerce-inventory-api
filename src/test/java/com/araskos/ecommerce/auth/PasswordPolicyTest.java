package com.araskos.ecommerce.auth;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PasswordPolicyTest {

    @Test
    void acceptsAReasonablePassword() {
        assertThatCode(() -> PasswordPolicy.check("Warehouse-Night-7", "ola@shop.local")).doesNotThrowAnyException();
    }

    @Test
    void refusesShortCommonLetterOnlyAndEmailBasedPasswords() {
        assertThatThrownBy(() -> PasswordPolicy.check("ab1", "x@y.z")).hasMessage("Password must be 8-72 characters");
        assertThatThrownBy(() -> PasswordPolicy.check("onlyletters", "x@y.z")).hasMessage("Password needs at least one letter and one digit");
        assertThatThrownBy(() -> PasswordPolicy.check("Password123!", "x@y.z")).hasMessage("This password is too common. Choose another one");
        assertThatThrownBy(() -> PasswordPolicy.check("karolina2026", "karolina@shop.local")).hasMessage("Password must not contain the email address");
    }
}
