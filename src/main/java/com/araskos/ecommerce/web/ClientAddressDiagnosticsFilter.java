package com.araskos.ecommerce.web;

import com.araskos.ecommerce.common.LogSanitizer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/** Temporary staging diagnostics; forwarded headers must be disabled to see the connecting peer. */
@Component
public class ClientAddressDiagnosticsFilter extends OncePerRequestFilter {
    private static final Logger LOG = LoggerFactory.getLogger(ClientAddressDiagnosticsFilter.class);
    private final boolean enabled;

    public ClientAddressDiagnosticsFilter(Environment environment) {
        enabled = environment.getProperty("app.client-address.diagnostics-enabled", Boolean.class, false)
                && !environment.getProperty("app.demo-mode", Boolean.class, false)
                && !environment.getProperty("DEMO_MODE", Boolean.class, false);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !enabled;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        LOG.info("Client address diagnostic: getRemoteAddr={} raw X-Forwarded-For={}",
                LogSanitizer.sanitize(request.getRemoteAddr()),
                LogSanitizer.sanitize(request.getHeader("X-Forwarded-For")));
        chain.doFilter(request, response);
    }
}
