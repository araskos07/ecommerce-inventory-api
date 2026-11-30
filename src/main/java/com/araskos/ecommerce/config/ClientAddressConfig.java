package com.araskos.ecommerce.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;

/**
 * Which proxies may name the client address (client-address.properties). Logged once at startup, so the
 * setting in effect on a server can be read from its log.
 */
@Slf4j
@Configuration
@PropertySource("classpath:client-address.properties")
public class ClientAddressConfig {

    private final Environment environment;

    public ClientAddressConfig(Environment environment) {
        this.environment = environment;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void logSetting() {
        log.info(describe(environment));
    }

    /** One line naming the effective forwarded-header setting. */
    public static String describe(Environment environment) {
        String strategy = environment.getProperty("server.forward-headers-strategy", "none");
        if (!"native".equalsIgnoreCase(strategy.trim())) {
            return "Client address: forwarded headers are ignored (server.forward-headers-strategy=%s), "
                    .formatted(strategy.trim()) + "the address of the connection is used";
        }
        return "Client address: X-Forwarded-For is trusted only from internal proxies [%s]; trusted proxies [%s]"
                .formatted(list(environment.getProperty("server.tomcat.remoteip.internal-proxies")),
                        list(environment.getProperty("server.tomcat.remoteip.trusted-proxies")));
    }

    private static String list(String value) {
        return value == null || value.isBlank() ? "none" : value.trim();
    }
}
