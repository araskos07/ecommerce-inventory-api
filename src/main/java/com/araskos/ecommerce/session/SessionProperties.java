package com.araskos.ecommerce.session;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * How long a sign-in lasts and how its refresh cookie is sent.
 *
 * @param lifetimeMinutes how long a session can be renewed after signing in (a working day by default);
 *                        the access tokens it hands out live much shorter (app.jwt.expiration-minutes)
 * @param cookieSecure    send the refresh cookie over HTTPS only; switch off only for plain-HTTP testing
 *                        on a host that is not localhost
 */
@ConfigurationProperties(prefix = "app.session")
public record SessionProperties(@DefaultValue("480") long lifetimeMinutes, @DefaultValue("true") boolean cookieSecure) {
}
