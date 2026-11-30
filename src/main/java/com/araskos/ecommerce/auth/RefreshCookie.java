package com.araskos.ecommerce.auth;

import com.araskos.ecommerce.session.SessionProperties;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;

/**
 * The refresh token's cookie: HttpOnly (scripts cannot read it), Secure, SameSite=Strict, and sent only to
 * {@value #PATH}, where the refresh and sign-out endpoints live. The "__Secure-" prefix stops a page on plain
 * HTTP from planting a cookie of the same name.
 */
@Component
public class RefreshCookie {

    public static final String PATH = "/api/auth/session";
    static final String SECURE_NAME = "__Secure-depotly-refresh";
    static final String PLAIN_NAME = "depotly-refresh";

    private final boolean secure;

    public RefreshCookie(SessionProperties properties) {
        this.secure = properties.cookieSecure();
    }

    public String name() {
        return secure ? SECURE_NAME : PLAIN_NAME;
    }

    public void write(HttpServletResponse response, String token, Instant expiresAt) {
        response.addHeader(HttpHeaders.SET_COOKIE, header(token, expiresAt));
    }

    /** The Set-Cookie value for a refresh token that lasts until the session ends. */
    public String header(String token, Instant expiresAt) {
        Duration maxAge = Duration.between(Instant.now(), expiresAt);
        return cookie(token, maxAge.isNegative() ? Duration.ZERO : maxAge).toString();
    }

    public void clear(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString());
    }

    /** The cookie's header value that ends it, for responses built as a ResponseEntity. */
    public String cleared() {
        return cookie("", Duration.ZERO).toString();
    }

    public Optional<String> read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        return cookies == null ? Optional.empty() : Arrays.stream(cookies)
                .filter(c -> name().equals(c.getName()) && c.getValue() != null && !c.getValue().isBlank())
                .map(Cookie::getValue).findFirst();
    }

    private ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from(name(), value).httpOnly(true).secure(secure).sameSite("Strict")
                .path(PATH).maxAge(maxAge).build();
    }
}
