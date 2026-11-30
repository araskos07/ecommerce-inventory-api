package com.araskos.ecommerce.web;

import com.araskos.ecommerce.common.LogSanitizer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Gives every request a short id (taken from X-Request-Id when a proxy sends a sensible one), returns it
 * in the response, puts it on every log line of that request, and writes one access log line per API call:
 *   GET /api/orders 200 14ms user=5 ip=203.0.113.7
 * Error responses also carry the id, so a person can quote it and the line is easy to find.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestLoggingFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Request-Id";
    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9-]{8,64}");
    private static final Logger ACCESS = LoggerFactory.getLogger("depotly.access");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String incoming = request.getHeader(HEADER);
        String requestId = incoming != null && SAFE_ID.matcher(incoming).matches()
                ? incoming : UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        long started = System.nanoTime();
        MDC.put("requestId", requestId);
        response.setHeader(HEADER, requestId);
        try {
            chain.doFilter(request, response);
        } finally {
            String path = request.getRequestURI();
            if (path.startsWith("/api/") && !path.equals("/api/health")) {
                long millis = (System.nanoTime() - started) / 1_000_000;
                int status = response.getStatus();
                String line = "{} {} {} {}ms user={} ip={}";
                Object[] args = {LogSanitizer.sanitize(request.getMethod()), LogSanitizer.sanitize(path), status, millis,
                        LogSanitizer.sanitize(MDC.get("userId")), LogSanitizer.sanitize(request.getRemoteAddr())};
                if (status >= 500) {
                    ACCESS.error(line, args);
                } else if (status == 401 || status == 403 || status == 429) {
                    ACCESS.warn(line, args);
                } else {
                    ACCESS.info(line, args);
                }
            }
            MDC.remove("requestId");
            MDC.remove("userId");
        }
    }
}
