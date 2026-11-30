package com.araskos.ecommerce.auth;

import com.araskos.ecommerce.audit.AuditLogRepository;
import com.araskos.ecommerce.security.JwtService;
import com.araskos.ecommerce.session.SessionService;
import com.araskos.ecommerce.session.RefreshToken;
import com.araskos.ecommerce.session.UserSessionRepository;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.UserService;
import com.araskos.ecommerce.user.dto.CreateUserRequest;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.Filter;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The short-lived access token, the rotating refresh cookie and the cross-site checks on the cookie endpoints. */
@SpringBootTest
class SessionTokenTests {

    // The __Host- prefix makes browsers refuse the cookie unless it is Secure, has Path=/ and no Domain, so a
    // sibling subdomain cannot plant one
    private static final String COOKIE = "__Host-depotly-refresh";

    @Autowired private WebApplicationContext context;
    @Autowired private UserService userService;
    @Autowired private UserSessionRepository sessions;
    @Autowired private com.araskos.ecommerce.session.RefreshTokenRepository refreshTokens;
    @Autowired private SessionService sessionService;
    @Autowired private AuditLogRepository auditLogs;
    @Autowired private JwtService jwtService;
    @Autowired private JwtDecoder jwtDecoder;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
    }

    @Test
    void signInSetsAnHttpOnlyStrictCookieScopedToTheSessionEndpoints() throws Exception {
        MvcResult result = login(staff());
        String body = result.getResponse().getContentAsString();
        String refresh = refreshCookie(result);
        assertThat(body).doesNotContain(refresh);
        String header = setCookie(result);
        assertThat(header).startsWith(COOKIE + "=").contains("Path=/;", "HttpOnly", "Secure", "SameSite=Strict")
                .doesNotContainIgnoringCase("Domain=");
        long maxAge = Long.parseLong(header.replaceAll(".*Max-Age=(\\d+).*", "$1"));
        assertThat(maxAge).isBetween(Duration.ofHours(8).minusMinutes(1).toSeconds(), Duration.ofHours(8).toSeconds());
        // The token never reaches the response body or a script-readable cookie
        assertThat(result.getResponse().getHeaders("Set-Cookie")).hasSize(1);
    }

    @Test
    void accessTokensLastFifteenMinutesAndExpiredOnesAreRefused() throws Exception {
        String email = staff();
        String token = JsonPath.read(login(email).getResponse().getContentAsString(), "$.token");
        var jwt = jwtDecoder.decode(token);
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt())).isLessThanOrEqualTo(Duration.ofMinutes(15));
        assertThat(jwt.getClaimAsString("use")).isEqualTo("access");
        me(token).andExpect(status().isOk());

        // The same session, but a token whose lifetime has run out
        Instant past = Instant.now().minus(Duration.ofMinutes(20));
        String expired = jwtService.encode(JwtClaimsSet.builder().id(jwt.getId()).subject(jwt.getSubject())
                .issuer("depotly-test").issuedAt(past).expiresAt(past.plus(Duration.ofMinutes(15)))
                .claim("use", "access").build());
        me(expired).andExpect(status().isUnauthorized());
        // A token signed by this server for another purpose is no access token
        String other = jwtService.encode(JwtClaimsSet.builder().id(jwt.getId()).subject(jwt.getSubject())
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300)).claim("use", "2fa").build());
        me(other).andExpect(status().isUnauthorized());
    }

    @Test
    void refreshRotatesTheCookieAndIssuesANewAccessToken() throws Exception {
        String first = refreshCookie(login(staff()));
        MvcResult renewed = mvc.perform(refresh(first)).andExpect(status().isOk())
                .andExpect(jsonPath("$.user.email").exists()).andExpect(jsonPath("$.permissions").isArray()).andReturn();
        String second = refreshCookie(renewed);
        assertThat(second).isNotEqualTo(first);
        me(JsonPath.read(renewed.getResponse().getContentAsString(), "$.token")).andExpect(status().isOk());
        String third = refreshCookie(mvc.perform(refresh(second)).andExpect(status().isOk()).andReturn());
        assertThat(third).isNotIn(first, second);
    }

    @Test
    void aReusedRefreshTokenEndsTheWholeSessionAndIsAudited() throws Exception {
        String email = staff();
        MvcResult login = login(email);
        String access = JsonPath.read(login.getResponse().getContentAsString(), "$.token");
        String first = refreshCookie(login);
        String second = refreshCookie(mvc.perform(refresh(first)).andExpect(status().isOk()).andReturn());
        String third = refreshCookie(mvc.perform(refresh(second)).andExpect(status().isOk()).andReturn());

        // The first token was replaced two refreshes ago: it can only be a copy
        MvcResult reused = mvc.perform(refresh(first)).andExpect(status().isUnauthorized()).andReturn();
        assertThat(setCookie(reused)).contains("Max-Age=0");
        // Everything of that session stops: the newest refresh token and the access tokens
        mvc.perform(refresh(third)).andExpect(status().isUnauthorized());
        me(access).andExpect(status().isUnauthorized());
        String sessionId = jwtDecoder.decode(access).getId();
        assertThat(sessions.findById(sessionId).orElseThrow().getRevokedReason()).isEqualTo("REFRESH_TOKEN_REUSED");
        assertThat(auditLogs.findAll()).anySatisfy(log -> {
            assertThat(log.getAction()).isEqualTo("auth.refresh.reuse");
            assertThat(log.getActorName()).isEqualTo("Token Tester");
        });
    }

    @Test
    void aTokenReplacedAMomentAgoIsAcceptedOnceWithoutANewCookie() throws Exception {
        MvcResult login = login(staff());
        String access = JsonPath.read(login.getResponse().getContentAsString(), "$.token");
        String first = refreshCookie(login);
        refreshCookie(mvc.perform(refresh(first)).andExpect(status().isOk()).andReturn());
        // A second tab that sent the same cookie at the same moment: an access token, and the browser keeps
        // the newest cookie from the first answer
        MvcResult late = mvc.perform(refresh(first)).andExpect(status().isOk()).andExpect(jsonPath("$.token").exists()).andReturn();
        assertThat(late.getResponse().getHeaders("Set-Cookie")).isEmpty();
        me(JsonPath.read(late.getResponse().getContentAsString(), "$.token")).andExpect(status().isOk());
        // Only once
        mvc.perform(refresh(first)).andExpect(status().isUnauthorized());
        me(access).andExpect(status().isUnauthorized());
    }

    @Test
    void theSecondChanceEndsAfterTenSecondsOrOnceTheNewTokenIsUsed() throws Exception {
        MvcResult login = login(staff());
        String first = refreshCookie(login);
        String second = refreshCookie(mvc.perform(refresh(first)).andExpect(status().isOk()).andReturn());
        RefreshToken replaced = refreshTokens.findById(com.araskos.ecommerce.security.OpaqueTokens.hash(first)).orElseThrow();
        replaced.setUsedAt(java.time.LocalDateTime.now().minusSeconds(11));
        refreshTokens.save(replaced);
        mvc.perform(refresh(first)).andExpect(status().isUnauthorized());
        mvc.perform(refresh(second)).andExpect(status().isUnauthorized());

        MvcResult other = login(staff());
        String a = refreshCookie(other);
        String b = refreshCookie(mvc.perform(refresh(a)).andExpect(status().isOk()).andReturn());
        refreshCookie(mvc.perform(refresh(b)).andExpect(status().isOk()).andReturn());
        // b is in use already, so a is a copy now even within the ten seconds
        mvc.perform(refresh(a)).andExpect(status().isUnauthorized());
    }

    @Test
    void unknownOrMissingCookiesAndEndedSessionsAreRefused() throws Exception {
        mvc.perform(refresh(null)).andExpect(status().isUnauthorized());
        mvc.perform(refresh("not-a-token")).andExpect(status().isUnauthorized());
        mvc.perform(refresh("A".repeat(43))).andExpect(status().isUnauthorized());

        MvcResult login = login(staff());
        String access = JsonPath.read(login.getResponse().getContentAsString(), "$.token");
        sessionService.end(jwtDecoder.decode(access).getId(), "ENDED_BY_OWNER");
        mvc.perform(refresh(refreshCookie(login))).andExpect(status().isUnauthorized());
    }

    @Test
    void refreshAndCookieSignOutRefuseCrossSiteRequests() throws Exception {
        String cookie = refreshCookie(login(staff()));
        // No custom header: a plain form or image request from another site
        mvc.perform(post("/api/auth/session/refresh").cookie(new Cookie(COOKIE, cookie))).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/session/logout").cookie(new Cookie(COOKIE, cookie))).andExpect(status().isForbidden());
        // Header present, but the browser says the request comes from elsewhere
        mvc.perform(refresh(cookie).header("Origin", "https://evil.example")).andExpect(status().isForbidden());
        mvc.perform(refresh(cookie).header("Origin", "null")).andExpect(status().isForbidden());
        mvc.perform(refresh(cookie).header("Sec-Fetch-Site", "cross-site")).andExpect(status().isForbidden());
        mvc.perform(logout(cookie).header("Sec-Fetch-Site", "same-site")).andExpect(status().isForbidden());
        // Nothing above used up the token or ended the session
        mvc.perform(refresh(cookie).header("Origin", "http://localhost").header("Sec-Fetch-Site", "same-origin"))
                .andExpect(status().isOk());
    }

    @Test
    void aRequestCarryingTwoRefreshCookiesIsRefusedWithoutUsingEither() throws Exception {
        String victim = refreshCookie(login(staff()));
        String planted = refreshCookie(login(staff()));
        MvcResult refused = mvc.perform(post("/api/auth/session/refresh").header("X-Requested-By", "depotly")
                        .cookie(new Cookie(COOKIE, planted), new Cookie(COOKIE, victim)))
                .andExpect(status().isUnauthorized()).andReturn();
        assertThat(setCookie(refused)).contains("Max-Age=0");
        // Neither token was used up: each still renews its own session
        mvc.perform(refresh(victim)).andExpect(status().isOk());
        mvc.perform(refresh(planted)).andExpect(status().isOk());
        // Cookies under other names (such as one a sibling subdomain could set) are ignored
        mvc.perform(post("/api/auth/session/refresh").header("X-Requested-By", "depotly")
                .cookie(new Cookie("__Secure-depotly-refresh", planted))).andExpect(status().isUnauthorized());
    }

    @Test
    void anEmptyDuplicateCountsAsASecondCookieToo() throws Exception {
        String token = refreshCookie(login(staff()));
        for (Cookie[] pair : List.of(new Cookie[]{new Cookie(COOKIE, token), new Cookie(COOKIE, "")},
                new Cookie[]{new Cookie(COOKIE, ""), new Cookie(COOKIE, token)})) {
            MvcResult refused = mvc.perform(post("/api/auth/session/refresh").header("X-Requested-By", "depotly").cookie(pair))
                    .andExpect(status().isUnauthorized()).andReturn();
            assertThat(setCookie(refused)).contains("Max-Age=0");
        }
        // The token was not used by the refused requests
        mvc.perform(refresh(token)).andExpect(status().isOk());
    }

    @Test
    void cookieSignOutEndsTheSessionAndClearsTheCookie() throws Exception {
        MvcResult login = login(staff());
        String access = JsonPath.read(login.getResponse().getContentAsString(), "$.token");
        String cookie = refreshCookie(login);
        MvcResult out = mvc.perform(logout(cookie)).andExpect(status().isNoContent()).andReturn();
        assertThat(setCookie(out)).startsWith(COOKIE + "=;").contains("Max-Age=0", "Path=/;");
        me(access).andExpect(status().isUnauthorized());
        mvc.perform(refresh(cookie)).andExpect(status().isUnauthorized());
        assertThat(sessions.findById(jwtDecoder.decode(access).getId()).orElseThrow().getRevokedReason()).isEqualTo("SIGNED_OUT");
        // Signing out without a cookie is harmless
        mvc.perform(logout(null)).andExpect(status().isNoContent());
    }

    @Test
    void bearerSignOutAlsoClearsTheCookie() throws Exception {
        MvcResult login = login(staff());
        String access = JsonPath.read(login.getResponse().getContentAsString(), "$.token");
        MvcResult out = mvc.perform(post("/api/auth/logout").header("Authorization", "Bearer " + access))
                .andExpect(status().isNoContent()).andReturn();
        assertThat(setCookie(out)).contains("Max-Age=0");
        mvc.perform(refresh(refreshCookie(login))).andExpect(status().isUnauthorized());
    }

    private String staff() {
        String email = "token-" + UUID.randomUUID() + "@shop.test";
        userService.create(new CreateUserRequest("Token", "Tester", email, null, "Secret123!", Role.SALES));
        return email;
    }

    private MvcResult login(String email) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"Secret123!\"}".formatted(email)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.token").exists()).andReturn();
    }

    private org.springframework.test.web.servlet.ResultActions me(String token) throws Exception {
        return mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token));
    }

    private static MockHttpServletRequestBuilder refresh(String cookie) {
        return withCookie(post("/api/auth/session/refresh"), cookie);
    }

    private static MockHttpServletRequestBuilder logout(String cookie) {
        return withCookie(post("/api/auth/session/logout"), cookie);
    }

    private static MockHttpServletRequestBuilder withCookie(MockHttpServletRequestBuilder request, String cookie) {
        request.header("X-Requested-By", "depotly");
        return cookie == null ? request : request.cookie(new Cookie(COOKIE, cookie));
    }

    private static String setCookie(MvcResult result) {
        List<String> headers = result.getResponse().getHeaders("Set-Cookie");
        assertThat(headers).hasSize(1);
        return headers.getFirst();
    }

    static String refreshCookie(MvcResult result) {
        String header = setCookie(result);
        assertThat(header).startsWith(COOKIE + "=");
        return header.substring(COOKIE.length() + 1, header.indexOf(';'));
    }
}
