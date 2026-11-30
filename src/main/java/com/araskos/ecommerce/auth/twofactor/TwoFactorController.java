package com.araskos.ecommerce.auth.twofactor;

import com.araskos.ecommerce.auth.AuthService;
import com.araskos.ecommerce.auth.RefreshCookie;
import com.araskos.ecommerce.auth.dto.AuthResponse;
import com.araskos.ecommerce.security.CurrentUser;
import com.araskos.ecommerce.session.ClientInfo;
import com.araskos.ecommerce.user.User;
import com.araskos.ecommerce.user.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Two-step sign-in: the second sign-in step (public, it carries the challenge from the password step) and the
 * signed-in person's own authenticator settings. Every code check counts towards the lock in {@link TwoFactorThrottle}.
 */
@Tag(name = "Authentication")
@RestController
@RequiredArgsConstructor
public class TwoFactorController {

    private final AuthService authService;
    private final TwoFactorService twoFactor;
    private final TwoFactorThrottle throttle;
    private final UserService userService;
    private final PasswordEncoder passwordEncoder;
    private final RefreshCookie refreshCookie;

    @Operation(summary = "Complete a sign-in with an authenticator or recovery code",
            description = "Takes the challenge from the password step and either the 6-digit code or a recovery code. "
                    + "For an owner who had to set up an authenticator, the first code confirms it and the answer lists "
                    + "the recovery codes once.")
    @SecurityRequirements
    @PostMapping("/api/auth/login/two-factor")
    public AuthResponse completeSignIn(@Valid @RequestBody SecondStep request, HttpServletRequest http,
                                       HttpServletResponse response) {
        var signIn = authService.completeTwoFactor(request.challenge(), request.code(), request.recoveryCode(), ClientInfo.of(http));
        refreshCookie.write(response, signIn.refreshToken(), signIn.sessionExpiresAt());
        return signIn.body();
    }

    @Operation(summary = "Set up an authenticator during sign-in",
            description = "For an owner who must use two-step sign-in and has no authenticator yet: returns the QR code, "
                    + "the secret and a new challenge bound to this setup. The sign-in completes with that challenge and "
                    + "the first code.")
    @SecurityRequirements
    @PostMapping("/api/auth/login/two-factor/setup")
    public AuthService.Enrolment setUpDuringSignIn(@Valid @RequestBody ChallengeOnly request) {
        return authService.beginEnrolment(request.challenge());
    }

    @Operation(summary = "Get your two-step sign-in status")
    @GetMapping("/api/auth/two-factor")
    public TwoFactorService.Status status(@AuthenticationPrincipal Jwt jwt) {
        return twoFactor.status(me(jwt));
    }

    @Operation(summary = "Start setting up an authenticator")
    @PostMapping("/api/auth/two-factor/setup")
    public TwoFactorService.Setup setUp(@AuthenticationPrincipal Jwt jwt) {
        return twoFactor.begin(me(jwt));
    }

    @Operation(summary = "Turn on two-step sign-in with a first code", description = "Returns the recovery codes once.")
    @PostMapping("/api/auth/two-factor/confirm")
    public RecoveryCodes confirm(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CodeRequest request) {
        User user = me(jwt);
        throttle.reserve(user.getId());
        List<String> codes = twoFactor.confirm(user, request.code());
        return accepted(user, codes);
    }

    @Operation(summary = "Replace your recovery codes", description = "Needs a current code from the app; returns the new codes once.")
    @PostMapping("/api/auth/two-factor/recovery-codes")
    public RecoveryCodes newRecoveryCodes(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CodeRequest request) {
        User user = me(jwt);
        throttle.reserve(user.getId());
        return accepted(user, twoFactor.regenerateRecoveryCodes(user, request.code()));
    }

    @Operation(summary = "Turn off two-step sign-in", description = "Needs your password; owners cannot turn it off.")
    @PostMapping("/api/auth/two-factor/disable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disable(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PasswordConfirmation request) {
        User user = me(jwt);
        throttle.reserve(user.getId());
        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new IllegalArgumentException("Your current password is not correct");
        }
        twoFactor.disable(user);
        throttle.succeeded(user.getId());
    }

    private RecoveryCodes accepted(User user, List<String> codes) {
        if (codes == null) {
            throw new IllegalArgumentException("The code is not correct");
        }
        throttle.succeeded(user.getId());
        return new RecoveryCodes(codes);
    }

    private User me(Jwt jwt) {
        return userService.findActive(CurrentUser.id(jwt));
    }

    public record SecondStep(@NotBlank(message = "Sign in again") String challenge,
                             @Size(max = 12) String code,
                             @Size(max = 40) String recoveryCode) {
    }

    public record ChallengeOnly(@NotBlank(message = "Sign in again") String challenge) {
    }

    public record CodeRequest(@NotBlank(message = "Enter the code from your app") @Size(max = 12) String code) {
    }

    public record PasswordConfirmation(@NotBlank(message = "Enter your current password") String password) {
    }

    public record RecoveryCodes(List<String> recoveryCodes) {
    }
}
