package com.araskos.ecommerce.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class ClientAddressDiagnosticsFilterTest {
    @Test
    void disabledByDefaultAndAlwaysDisabledInDemo(CapturedOutput output) throws Exception {
        for (MockEnvironment environment : new MockEnvironment[]{new MockEnvironment(),
                new MockEnvironment().withProperty("app.client-address.diagnostics-enabled", "false"),
                new MockEnvironment().withProperty("app.client-address.diagnostics-enabled", "true").withProperty("app.demo-mode", "true"),
                new MockEnvironment().withProperty("app.client-address.diagnostics-enabled", "true").withProperty("DEMO_MODE", "true")}) {
            var filter = new ClientAddressDiagnosticsFilter(environment);
            assertThat(filter.shouldNotFilter(new MockHttpServletRequest())).isTrue();
            filter.doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(), (request, response) -> {});
        }
        assertThat(output.getAll()).doesNotContain("Client address diagnostic:");
    }

    @Test
    void stagingOptInLogsPeerAndRawForwardedChainAndContinuesRequest(CapturedOutput output) throws Exception {
        var filter = new ClientAddressDiagnosticsFilter(new MockEnvironment()
                .withProperty("app.client-address.diagnostics-enabled", "true"));
        var request = new MockHttpServletRequest();
        request.setRemoteAddr("10.1.2.3");
        request.addHeader("X-Forwarded-For", "198.51.100.7, 10.1.2.4");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> ((MockHttpServletResponse) res).setStatus(204));
        assertThat(response.getStatus()).isEqualTo(204);
        assertThat(output.getAll()).contains("getRemoteAddr=10.1.2.3 raw X-Forwarded-For=198.51.100.7, 10.1.2.4");
    }
}
