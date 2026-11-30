package com.araskos.ecommerce.auth.reset;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The page behind a reset link. The token travels in the request body, never in a URL the server sees: the link
 * itself keeps it in the address fragment (#/reset/...), which browsers do not send.
 */
@Tag(name = "Authentication")
@RestController
@RequestMapping("/api/auth/password-reset")
@RequiredArgsConstructor
public class PasswordResetController {

    private final PasswordResetService resets;

    @Operation(summary = "Check a password reset link")
    @SecurityRequirements
    @PostMapping("/check")
    public PasswordResetService.Preview check(@Valid @RequestBody TokenOnly request) {
        return resets.check(request.token());
    }

    @Operation(summary = "Set a new password with a reset link", description = "Single use; ends every session of the account.")
    @SecurityRequirements
    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reset(@Valid @RequestBody NewPassword request) {
        resets.complete(request.token(), request.password());
    }

    public record TokenOnly(@NotBlank @Size(max = 100) String token) {
    }

    public record NewPassword(@NotBlank @Size(max = 100) String token,
                              @NotBlank @Size(min = 8, max = 72, message = "Password must be 8-72 characters") String password) {
    }
}
