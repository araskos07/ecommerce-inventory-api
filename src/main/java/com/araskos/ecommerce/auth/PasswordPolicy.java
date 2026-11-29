package com.araskos.ecommerce.auth;

import java.util.Locale;
import java.util.Set;

/**
 * Rules for staff passwords, following the NIST guideline: a minimum length, no well-known passwords,
 * nothing taken from the email address. Letters and digits are both required.
 */
public final class PasswordPolicy {

    private static final Set<String> COMMON = Set.of(
            "password", "password1", "password123", "passw0rd", "12345678", "123456789", "1234567890",
            "qwerty123", "qwertyui", "abc12345", "letmein1", "welcome1", "iloveyou1", "admin123", "admin1234",
            "11111111", "00000000", "asdf1234", "zaq12wsx", "football1", "monkey123", "dragon123");

    private PasswordPolicy() {
    }

    /** Throws IllegalArgumentException with a message for the person when the password is too weak. */
    public static void check(String password, String email) {
        if (password == null || password.length() < 8 || password.length() > 72) {
            throw new IllegalArgumentException("Password must be 8-72 characters");
        }
        if (!password.chars().anyMatch(Character::isLetter) || !password.chars().anyMatch(Character::isDigit)) {
            throw new IllegalArgumentException("Password needs at least one letter and one digit");
        }
        String lower = password.toLowerCase(Locale.ROOT);
        if (COMMON.contains(lower) || COMMON.contains(lower.replaceAll("[^a-z0-9]", ""))) {
            throw new IllegalArgumentException("This password is too common. Choose another one");
        }
        if (email != null) {
            String name = email.toLowerCase(Locale.ROOT).split("@")[0];
            if (name.length() >= 4 && lower.contains(name)) {
                throw new IllegalArgumentException("Password must not contain the email address");
            }
        }
    }
}
