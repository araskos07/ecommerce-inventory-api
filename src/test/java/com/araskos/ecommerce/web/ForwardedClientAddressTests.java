package com.araskos.ecommerce.web;

import com.araskos.ecommerce.config.ClientAddressConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/** By default a request from a private-network proxy (here the loopback address) is trusted to name the client. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.jpa.hibernate.ddl-auto=update")
class ForwardedClientAddressTests {

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Environment environment;

    @Test
    void theAddressFromAnInternalProxyIsTheClientAddress() throws Exception {
        assertThat(ClientAddressSupport.recordedAddress(port, jdbc, "203.0.113.7")).isEqualTo("203.0.113.7");
    }

    @Test
    void theDefaultTrustsThePrivateAndLoopbackNetworksAsSpringBootDoes() {
        assertThat(environment.getProperty("server.forward-headers-strategy")).isEqualTo("native");
        assertThat(environment.getProperty("server.tomcat.remoteip.internal-proxies"))
                .isEqualTo(new org.springframework.boot.tomcat.autoconfigure.TomcatServerProperties().getRemoteip().getInternalProxies());
        assertThat(ClientAddressConfig.describe(environment))
                .startsWith("Client address: X-Forwarded-For is trusted only from internal proxies [10.0.0.0/8, ")
                .endsWith("; trusted proxies [none]");
    }
}
