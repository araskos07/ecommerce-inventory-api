package com.araskos.ecommerce.auth.twofactor;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Two-step sign-in settings.
 *
 * @param encryptionKey key material for the stored authenticator secrets (TOTP_ENCRYPTION_KEY, 32+ characters)
 * @param ownerRequired owners must use two-step sign-in. There is no environment variable for it: deployments
 *                      always require it, and only the automated tests switch it off so that their owner
 *                      accounts can sign in with a password (the requirement has its own tests)
 * @param issuer        the name authenticator apps show next to the code
 */
@ConfigurationProperties(prefix = "app.two-factor")
public record TwoFactorProperties(String encryptionKey, @DefaultValue("true") boolean ownerRequired,
                                  @DefaultValue("Depotly") String issuer) {
}
