package com.araskos.ecommerce.security;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import com.araskos.ecommerce.user.Role;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;

import javax.crypto.SecretKey;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Stateless security: every API call carries a short-lived JWT access token in the Authorization header. Only
 * the refresh and cookie sign-out endpoints read a cookie, and they check that the request comes from this site.
 * The token only proves who is calling. Their role is read from the database on every request,
 * so a role change or a deactivated account takes effect immediately, not when the token expires.
 */
@Configuration
@EnableMethodSecurity
@org.springframework.boot.context.properties.EnableConfigurationProperties(com.araskos.ecommerce.session.SessionProperties.class)
public class SecurityConfig {

    /**
     * Content Security Policy: scripts only from this site, no inline scripts, no framing. Inline styles
     * stay allowed because the interface sets widths and colours on elements (meters, charts).
     */
    static final String CONTENT_SECURITY_POLICY = String.join("; ",
            "default-src 'self'",
            "script-src 'self'",
            "style-src 'self' 'unsafe-inline'",
            "font-src 'self'",
            "img-src 'self' data: blob:",
            "connect-src 'self'",
            "manifest-src 'self'",
            "object-src 'none'",
            "base-uri 'self'",
            "form-action 'self'",
            "frame-ancestors 'none'");

    private final com.araskos.ecommerce.user.UserRepository userRepository;
    private final com.araskos.ecommerce.session.SessionService sessionService;
    private final org.springframework.beans.factory.ObjectProvider<com.araskos.ecommerce.auth.twofactor.TwoFactorService> twoFactor;

    public SecurityConfig(com.araskos.ecommerce.user.UserRepository userRepository,
                          com.araskos.ecommerce.session.SessionService sessionService,
                          org.springframework.beans.factory.ObjectProvider<com.araskos.ecommerce.auth.twofactor.TwoFactorService> twoFactor) {
        this.twoFactor = twoFactor;
        this.userRepository = userRepository;
        this.sessionService = sessionService;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers(h -> h
                        .contentSecurityPolicy(c -> c.policyDirectives(CONTENT_SECURITY_POLICY))
                        .frameOptions(f -> f.deny())
                        .referrerPolicy(r -> r.policy(
                                org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                        // Sent only over HTTPS; tells browsers to never use plain HTTP for this site again
                        .httpStrictTransportSecurity(hsts -> hsts.includeSubDomains(true).maxAgeInSeconds(31_536_000))
                        .addHeaderWriter(new org.springframework.security.web.header.writers.StaticHeadersWriter(
                                "Permissions-Policy", "camera=(), microphone=(), geolocation=(), payment=(), usb=()"))
                        .addHeaderWriter(new org.springframework.security.web.header.writers.StaticHeadersWriter(
                                "Cross-Origin-Opener-Policy", "same-origin")))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/", "/index.html", "/css/**", "/js/**", "/img/**",
                                "/fonts/**", "/uploads/**", "/favicon.ico", "/error", "/manifest.webmanifest", "/icons/**",
                                "/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/login", "/api/auth/login/two-factor",
                                "/api/auth/login/two-factor/setup", "/api/auth/password-reset",
                                "/api/auth/password-reset/check").permitAll()
                        // Read the refresh cookie instead of an access token; guarded against cross-site requests
                        .requestMatchers(HttpMethod.POST, "/api/auth/session/refresh", "/api/auth/session/logout").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/health").permitAll()
                        // Every other API call needs a signed-in staff member; the exact permission
                        // is checked on each endpoint with @PreAuthorize
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().permitAll())
                .oauth2ResourceServer(o -> o
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter()))
                        .authenticationEntryPoint((req, res, ex) -> writeProblem(res, HttpStatus.UNAUTHORIZED,
                                "Please sign in to continue"))
                        .accessDeniedHandler((req, res, ex) -> writeProblem(res, HttpStatus.FORBIDDEN,
                                "Your account does not have access to this action")))
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, res, ex) -> writeProblem(res, HttpStatus.UNAUTHORIZED,
                                "Please sign in to continue"))
                        .accessDeniedHandler((req, res, ex) -> writeProblem(res, HttpStatus.FORBIDDEN,
                                "Your account does not have access to this action")));
        return http.build();
    }

    /**
     * Looks the caller up and grants ROLE_X plus every permission of their current role.
     * Deactivated accounts, customers and ended sessions are refused with 401 even if the token has not expired.
     */
    private JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            if (!JwtService.ACCESS.equals(jwt.getClaimAsString(JwtService.USE))) {
                throw new org.springframework.security.authentication.BadCredentialsException("Not an access token");
            }
            Long userId = CurrentUser.id(jwt);
            com.araskos.ecommerce.session.UserSession session = sessionService.open(jwt.getId(), userId)
                    .orElseThrow(() -> new org.springframework.security.authentication.DisabledException("This session has ended"));
            sessionService.touch(jwt.getId());
            // Every log line of this request shows who made it (see RequestLoggingFilter)
            org.slf4j.MDC.put("userId", String.valueOf(userId));
            com.araskos.ecommerce.user.User user = userRepository.findByIdAndDeletedAtIsNull(userId)
                    .filter(u -> u.getRole().isStaff())
                    .orElseThrow(() -> new org.springframework.security.authentication.DisabledException(
                            "This account is no longer active"));
            // A role that needs two-step sign-in (owner) only works in a session that was opened with it, so a
            // password-only session does not gain owner rights when its person is promoted
            if (!session.isSecondFactor() && twoFactor.getObject().required(user)) {
                throw new org.springframework.security.authentication.DisabledException("Two-step sign-in is required");
            }
            Role role = user.getRole();
            List<GrantedAuthority> authorities = new ArrayList<>();
            authorities.add(new SimpleGrantedAuthority("ROLE_" + role.name()));
            role.permissions().forEach(p -> authorities.add(new SimpleGrantedAuthority(p.name())));
            return authorities;
        });
        return converter;
    }

    @Bean
    public JwtEncoder jwtEncoder(SecretKey jwtSigningKey) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(jwtSigningKey));
    }

    @Bean
    public JwtDecoder jwtDecoder(SecretKey jwtSigningKey) {
        return NimbusJwtDecoder.withSecretKey(jwtSigningKey).macAlgorithm(MacAlgorithm.HS256).build();
    }

    private static void writeProblem(jakarta.servlet.http.HttpServletResponse res, HttpStatus status, String detail)
            throws IOException {
        res.setStatus(status.value());
        res.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        res.getWriter().write("{\"status\":%d,\"title\":\"%s\",\"detail\":\"%s\"}"
                .formatted(status.value(), status.getReasonPhrase(), detail));
    }
}
