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
import java.util.List;
import java.util.Optional;

/**
 * The refresh token's cookie: HttpOnly (scripts cannot read it), Secure and SameSite=Strict. Its name carries the
 * "__Host-" prefix, so browsers only accept it from this exact host over HTTPS, with Path=/ and without a Domain
 * attribute: a sibling subdomain cannot plant one to fix a victim to its own session. Because the prefix requires
 * Path=/, the cookie reaches every path, and only the endpoints under {@value #ENDPOINTS} ever read it.
 * A request that carries the cookie more than once is refused without using any of them.
 */
@Component
public class RefreshCookie {

    /** Where the endpoints that read the cookie live. */
    public static final String ENDPOINTS = "/api/auth/session";
    static final String SECURE_NAME = "__Host-depotly-refresh";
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
        response.addHeader(HttpHeaders.SET_COOKIE, cleared());
    }

    /** The cookie's header value that ends it, for responses built as a ResponseEntity. */
    public String cleared() {
        return cookie("", Duration.ZERO).toString();
    }

    /** The token, or empty when there is none or when the cookie came more than once (see {@link #duplicated}). */
    public Optional<String> read(HttpServletRequest request) {
        // Every occurrence counts, empty ones too: only a single, non-empty cookie is used
        List<String> values = values(request);
        return values.size() == 1 && !values.getFirst().isBlank() ? Optional.of(values.getFirst()) : Optional.empty();
    }

    /** True when the request carries more than one refresh cookie, which a well-behaved browser never sends. */
    public boolean duplicated(HttpServletRequest request) {
        return values(request).size() > 1;
    }

    private List<String> values(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        return cookies == null ? List.of() : Arrays.stream(cookies)
                .filter(c -> name().equals(c.getName()))
                .map(c -> c.getValue() == null ? "" : c.getValue()).toList();
    }

    private ResponseCookie cookie(String value, Duration maxAge) {
        // No domain() on purpose: a host-only cookie, as the __Host- prefix demands
        return ResponseCookie.from(name(), value).httpOnly(true).secure(secure).sameSite("Strict")
                .path("/").maxAge(maxAge).build();
    }
}
