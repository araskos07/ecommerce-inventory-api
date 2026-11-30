package com.araskos.ecommerce.auth;

import com.araskos.ecommerce.auth.dto.AuthResponse;
import com.araskos.ecommerce.auth.dto.LoginRequest;
import com.araskos.ecommerce.security.CurrentUser;
import com.araskos.ecommerce.session.ClientInfo;
import com.araskos.ecommerce.session.SessionService;
import com.araskos.ecommerce.session.UserSession;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import com.araskos.ecommerce.user.Permission;
import com.araskos.ecommerce.user.User;
import com.araskos.ecommerce.user.UserService;
import com.araskos.ecommerce.user.dto.UserResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final UserService userService;
    private final SessionService sessionService;
    private final RefreshCookie refreshCookie;

    /**
     * The password step. When the sign-in is complete the access token is in the body and the refresh token in
     * an HttpOnly cookie; when a second step is due the body carries the challenge for it.
     */
    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest http,
                              jakarta.servlet.http.HttpServletResponse response) {
        return deliver(authService.login(request, ClientInfo.of(http)), refreshCookie, response);
    }

    /** Ends this device's session; the token stops working at once and the refresh cookie is removed. */
    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@AuthenticationPrincipal Jwt jwt, jakarta.servlet.http.HttpServletResponse response) {
        sessionService.end(jwt.getId(), "SIGNED_OUT");
        refreshCookie.clear(response);
    }

    /** Sets the refresh cookie when the step started a session, and returns the body. */
    static AuthResponse deliver(SignIn signIn, RefreshCookie cookie, jakarta.servlet.http.HttpServletResponse response) {
        if (signIn.refreshToken() != null) {
            cookie.write(response, signIn.refreshToken(), signIn.sessionExpiresAt());
        }
        return signIn.body();
    }

    /** The devices this person is signed in on, newest activity first. */
    @GetMapping("/sessions")
    public List<MySession> sessions(@AuthenticationPrincipal Jwt jwt) {
        return sessionService.activeFor(CurrentUser.id(jwt)).stream()
                .map(s -> MySession.from(s, jwt.getId()))
                .toList();
    }

    /** "Sign out other devices": every session except this one ends. */
    @PostMapping("/sessions/end-others")
    public EndedSessions endOtherSessions(@AuthenticationPrincipal Jwt jwt) {
        return new EndedSessions(sessionService.endOthers(CurrentUser.id(jwt), jwt.getId(), "SIGNED_OUT_ELSEWHERE"));
    }

    /** The signed-in staff member and what they are allowed to do (the UI hides what they cannot use). */
    @GetMapping("/me")
    @Transactional(readOnly = true)
    public Me me(@AuthenticationPrincipal Jwt jwt) {
        User user = userService.findActive(CurrentUser.id(jwt));
        return new Me(UserResponse.from(user), user.getRole().permissions());
    }

    /** Any staff member can change their own password; the current one is required. */
    @PostMapping("/password")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void changePassword(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PasswordChange request) {
        authService.changePassword(CurrentUser.id(jwt), jwt.getId(), request.currentPassword(), request.newPassword());
    }

    public record PasswordChange(
            @jakarta.validation.constraints.NotBlank(message = "Enter your current password") String currentPassword,
            @jakarta.validation.constraints.NotBlank
            @jakarta.validation.constraints.Size(min = 8, max = 72, message = "Password must be 8-72 characters") String newPassword) {
    }

    public record Me(UserResponse user, Set<Permission> permissions) {
    }

    public record MySession(String id, String device, String ipAddress, LocalDateTime signedInAt,
                            LocalDateTime lastSeenAt, boolean current) {
        static MySession from(UserSession s, String currentId) {
            return new MySession(s.getId(), ClientInfo.device(s.getUserAgent()), s.getIpAddress(),
                    s.getCreatedAt(), s.getLastSeenAt(), s.getId().equals(currentId));
        }
    }

    public record EndedSessions(int ended) {
    }
}
