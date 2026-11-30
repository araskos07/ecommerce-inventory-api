package com.araskos.ecommerce.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

class ClientAddressConfigTest {

    @Test
    void namesTheInternalAndTrustedProxies() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("server.forward-headers-strategy", "NATIVE")
                .withProperty("server.tomcat.remoteip.internal-proxies", " 10.0.0.0/8 ")
                .withProperty("server.tomcat.remoteip.trusted-proxies", "203.0.113.0/24");
        assertThat(ClientAddressConfig.describe(environment)).isEqualTo(
                "Client address: X-Forwarded-For is trusted only from internal proxies [10.0.0.0/8]; trusted proxies [203.0.113.0/24]");
    }

    @Test
    void saysWhenForwardedHeadersAreIgnored() {
        assertThat(ClientAddressConfig.describe(new MockEnvironment().withProperty("server.forward-headers-strategy", "none")))
                .isEqualTo("Client address: forwarded headers are ignored (server.forward-headers-strategy=none), "
                        + "the address of the connection is used");
        assertThat(ClientAddressConfig.describe(new MockEnvironment())).contains("forwarded headers are ignored");
    }
}
