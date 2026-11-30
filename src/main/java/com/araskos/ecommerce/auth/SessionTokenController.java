package com.araskos.ecommerce.auth;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The only endpoints that read the refresh cookie (under {@value RefreshCookie#ENDPOINTS}). Both need the
 * cross-site check of {@link SessionRequestGuard}; neither takes an access token.
 */
@Tag(name = "Authentication")
@RestController
@RequestMapping(RefreshCookie.ENDPOINTS)
@RequiredArgsConstructor
public class SessionTokenController {

    private final AuthService authService;
    private final RefreshCookie refreshCookie;
    private final SessionRequestGuard guard;

    @Operation(summary = "Renew the session with the refresh cookie",
            description = "Uses up the refresh token in the cookie and returns a new access token with the next refresh "
                    + "token. A refresh token that was already used ends the whole session. Needs the header "
                    + SessionRequestGuard.HEADER + ": " + SessionRequestGuard.VALUE + ".")
    @SecurityRequirements
    @PostMapping("/refresh")
    public ResponseEntity<?> refresh(HttpServletRequest request) {
        guard.check(request);
        // Two refresh cookies at once means one was planted: use neither (read() is empty then)
        SignIn renewed = refreshCookie.read(request).map(authService::refresh).orElse(null);
        if (renewed == null) {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, "Please sign in to continue");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                    .header(HttpHeaders.SET_COOKIE, refreshCookie.cleared()).body(problem);
        }
        var ok = ResponseEntity.ok();
        if (renewed.refreshToken() != null) {
            ok.header(HttpHeaders.SET_COOKIE, refreshCookie.header(renewed.refreshToken(), renewed.sessionExpiresAt()));
        }
        return ok.body(renewed.body());
    }

    @Operation(summary = "Sign out with the refresh cookie",
            description = "Ends the session the cookie belongs to and removes the cookie. Needs the header "
                    + SessionRequestGuard.HEADER + ": " + SessionRequestGuard.VALUE + ".")
    @SecurityRequirements
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        guard.check(request);
        refreshCookie.read(request).ifPresent(authService::signOut);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, refreshCookie.cleared()).build();
    }
}
