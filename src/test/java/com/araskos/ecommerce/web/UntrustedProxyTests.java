package com.araskos.ecommerce.web;

import com.araskos.ecommerce.config.ClientAddressConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * With INTERNAL_PROXIES naming only the platform's proxy network, a caller from anywhere else cannot choose
 * its own address with a forwarded-for header.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.jpa.hibernate.ddl-auto=update", "server.forward-headers-strategy=native",
                "INTERNAL_PROXIES=192.0.2.0/24"})
class UntrustedProxyTests {

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Environment environment;

    @Test
    void aForwardedForHeaderFromAnUntrustedAddressIsIgnored() throws Exception {
        assertThat(ClientAddressSupport.recordedAddress(port, jdbc, "203.0.113.7")).isEqualTo("127.0.0.1");
    }

    @Test
    void theStartupLineNamesTheProxiesInEffect() {
        assertThat(ClientAddressConfig.describe(environment)).isEqualTo(
                "Client address: X-Forwarded-For is trusted only from internal proxies [192.0.2.0/24]; trusted proxies [none]");
    }
}
