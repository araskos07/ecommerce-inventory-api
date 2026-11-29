package com.araskos.ecommerce.session;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ClientInfoTest {

    @Test
    void namesCommonBrowsersAndSystems() {
        assertThat(ClientInfo.device("Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36"))
                .isEqualTo("Chrome on macOS");
        assertThat(ClientInfo.device("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0 Safari/537.36 Edg/131.0"))
                .isEqualTo("Edge on Windows");
        assertThat(ClientInfo.device("Mozilla/5.0 (Linux; Android 14) Gecko/124.0 Firefox/124.0")).isEqualTo("Firefox on Android");
        assertThat(ClientInfo.device("curl/8.4.0")).isEqualTo("API client");
        assertThat(ClientInfo.device(null)).isEqualTo("Unknown device");
    }
}
