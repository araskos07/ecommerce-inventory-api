package com.araskos.ecommerce.security;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.jwt.Jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CurrentUserTest {

    @Test
    void readsNumericSubjects() {
        assertThat(CurrentUser.id(token("42"))).isEqualTo(42L);
    }

    @Test
    void malformedOrOverflowingSubjectsFailAuthentication() {
        for (String subject : new String[]{"abc", "", "9223372036854775808", "1\r\n2"}) {
            assertThatThrownBy(() -> CurrentUser.id(token(subject)))
                    .isInstanceOf(BadCredentialsException.class);
        }
    }

    @Test
    void missingSubjectFailsAuthentication() {
        Jwt jwt = Jwt.withTokenValue("test").header("alg", "HS256").claim("name", "Test").build();
        assertThatThrownBy(() -> CurrentUser.id(jwt)).isInstanceOf(BadCredentialsException.class);
    }

    private static Jwt token(String subject) {
        return Jwt.withTokenValue("test").header("alg", "HS256").subject(subject).build();
    }
}
