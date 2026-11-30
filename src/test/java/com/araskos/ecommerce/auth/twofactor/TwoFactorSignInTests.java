package com.araskos.ecommerce.auth.twofactor;

import com.araskos.ecommerce.audit.AuditLogRepository;
import com.araskos.ecommerce.session.SignInAttemptRepository;
import com.araskos.ecommerce.throttle.CounterStore;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.UserService;
import com.araskos.ecommerce.user.dto.CreateUserRequest;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.io.ByteArrayOutputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Two-step sign-in as deployments run it: required for owners, optional for managers. */
@SpringBootTest(properties = "app.two-factor.owner-required=true")
class TwoFactorSignInTests {

    private static final String PASSWORD = "Secret123!";
    private static final Instant NOW = Instant.parse("2026-11-30T10:00:10Z");

    @Autowired private WebApplicationContext context;
    @Autowired private UserService userService;
    @Autowired private TwoFactorService twoFactorService;
    @Autowired private TwoFactorSecretRepository secrets;
    @Autowired private AuditLogRepository auditLogs;
    @Autowired private SignInAttemptRepository attempts;
    @Autowired private CounterStore counters;
    @Autowired private org.springframework.jdbc.core.JdbcTemplate jdbc;

    private MockMvc mvc;
    private final List<Long> created = new ArrayList<>();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
        at(NOW);
    }

    @AfterEach
    void tearDown() {
        twoFactorService.useClock(Clock.systemUTC());
        // Counters outlive this test's database rows; do not leave a lock on a user id another test may reuse
        created.forEach(id -> counters.remove("2fa:" + id));
    }

    @Test
    void anOwnerWithoutAuthenticatorMustSetOneUpBeforeTheSignInCompletes() throws Exception {
        String email = staff(Role.OWNER);
        MvcResult first = login(email).andExpect(status().isOk())
                .andExpect(jsonPath("$.twoFactor").value("ENROL"))
                .andExpect(jsonPath("$.token").doesNotExist()).andReturn();
        assertThat(first.getResponse().getHeaders("Set-Cookie")).isEmpty();
        String challenge = JsonPath.read(first.getResponse().getContentAsString(), "$.challenge");
        // The challenge is no access token
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + challenge)).andExpect(status().isUnauthorized());

        String setup = mvc.perform(json(post("/api/auth/login/two-factor/setup"), "{\"challenge\":\"" + challenge + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.qrCode").value(org.hamcrest.Matchers.startsWith("data:image/svg+xml;base64,")))
                .andExpect(jsonPath("$.otpauthUri").value(org.hamcrest.Matchers.startsWith("otpauth://totp/Depotly:")))
                .andReturn().getResponse().getContentAsString();
        byte[] secret = base32(JsonPath.read(setup, "$.secret"));
        // Stored encrypted, not as the secret the app shows
        String stored = secrets.findById(id(email)).orElseThrow().getSecretCipher();
        assertThat(stored).startsWith("v1:").doesNotContain((String) JsonPath.read(setup, "$.secret"));

        String bound = JsonPath.read(setup, "$.challenge");
        // The challenge from the password step does not complete an enrolment; the one bound to this setup does
        complete(challenge, code(secret, 0), null).andExpect(status().isUnauthorized());
        complete(bound, "000000".equals(code(secret, 0)) ? "111111" : "000000", null).andExpect(status().isUnauthorized());
        MvcResult done = complete(bound, code(secret, 0), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.token").exists())
                .andExpect(jsonPath("$.recoveryCodes.length()").value(10)).andReturn();
        assertThat(done.getResponse().getHeader("Set-Cookie")).contains("HttpOnly");
        assertThat(audited("auth.two-factor.on", email)).isTrue();

        // From now on the password alone is not enough
        login(email).andExpect(jsonPath("$.twoFactor").value("CODE")).andExpect(jsonPath("$.token").doesNotExist());
    }

    @Test
    void codesOfTheNeighbouringStepsWorkAndOlderOrFartherOnesDoNot() throws Exception {
        String email = staff(Role.MANAGER);
        byte[] secret = enrolSignedIn(email);  // used the step of NOW
        at(NOW.plusSeconds(90));               // the clock is now at step 3
        complete(challenge(email), code(secret, 1), null).andExpect(status().isUnauthorized()); // two steps behind
        complete(challenge(email), code(secret, 5), null).andExpect(status().isUnauthorized()); // two steps ahead
        complete(challenge(email), code(secret, 2), null).andExpect(status().isOk());           // one step behind
        complete(challenge(email), code(secret, 4), null).andExpect(status().isOk());           // one step ahead
        // The current step's code is older than the last accepted one now
        complete(challenge(email), code(secret, 3), null).andExpect(status().isUnauthorized());
    }

    @Test
    void aCodeCannotBeUsedTwiceEvenWithinItsOwnThirtySeconds() throws Exception {
        String email = staff(Role.MANAGER);
        byte[] secret = enrolSignedIn(email);
        at(NOW.plusSeconds(30));
        String code = code(secret, 1);
        complete(challenge(email), code, null).andExpect(status().isOk());
        complete(challenge(email), code, null).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("The code is not correct"));
        assertThat(attempts.search(true, PageRequest.of(0, 50)).getContent())
                .anyMatch(a -> email.equals(a.getEmail()) && a.getReason().name().equals("WRONG_CODE"));
    }

    @Test
    void recoveryCodesWorkOnceEach() throws Exception {
        String email = staff(Role.MANAGER);
        String token = signIn(email);
        List<String> codes = confirm(token, setUp(token));
        complete(challenge(email), null, codes.get(0).toUpperCase().replace("-", " ")).andExpect(status().isOk());
        complete(challenge(email), null, codes.get(0)).andExpect(status().isUnauthorized());
        assertThat(audited("auth.recovery-code", email)).isTrue();
        String fresh = JsonPath.read(complete(challenge(email), null, codes.get(1)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.token");
        mvc.perform(get("/api/auth/two-factor").header("Authorization", "Bearer " + fresh))
                .andExpect(jsonPath("$.enabled").value(true)).andExpect(jsonPath("$.recoveryCodesLeft").value(8));
    }

    @Test
    void wrongCodesLockCodeEntryLikeWrongPasswords() throws Exception {
        String email = staff(Role.MANAGER);
        byte[] secret = enrolSignedIn(email);
        at(NOW.plusSeconds(60));
        String wrong = code(secret, 2).equals("123456") ? "654321" : "123456";
        for (int i = 0; i < 5; i++) {
            complete(challenge(email), wrong, null).andExpect(status().isUnauthorized());
        }
        complete(challenge(email), code(secret, 2), null).andExpect(status().isTooManyRequests());
        complete(challenge(email), null, "abcd-efgh-jkmn-pqrs").andExpect(status().isTooManyRequests());
        assertThat(attempts.search(true, PageRequest.of(0, 50)).getContent())
                .anyMatch(a -> email.equals(a.getEmail()) && a.getReason().name().equals("LOCKED"));
    }

    @Test
    void aChallengeEndsWhenThePasswordChanges() throws Exception {
        String email = staff(Role.MANAGER);
        byte[] secret = enrolSignedIn(email);
        String challenge = challenge(email);
        String token = signInWithCode(email, secret, 1);
        mvc.perform(json(post("/api/auth/password").header("Authorization", "Bearer " + token),
                "{\"currentPassword\":\"Secret123!\",\"newPassword\":\"Another-Pass-42\"}")).andExpect(status().isNoContent());
        complete(challenge, code(secret, 2), null).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("This sign-in has expired. Please sign in again."));
        complete("not-a-challenge", code(secret, 2), null).andExpect(status().isUnauthorized());
    }

    @Test
    void managersChooseAndOwnersCannotTurnItOff() throws Exception {
        String manager = staff(Role.MANAGER);
        login(manager).andExpect(jsonPath("$.token").exists());
        byte[] secret = enrolSignedIn(manager);
        String token = signInWithCode(manager, secret, 1);
        mvc.perform(json(post("/api/auth/two-factor/disable").header("Authorization", "Bearer " + token), "{\"password\":\"wrong\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(json(post("/api/auth/two-factor/disable").header("Authorization", "Bearer " + token), "{\"password\":\"Secret123!\"}"))
                .andExpect(status().isNoContent());
        login(manager).andExpect(jsonPath("$.token").exists());

        String owner = staff(Role.OWNER);
        String ownerToken = enrolOwner(owner);
        mvc.perform(json(post("/api/auth/two-factor/disable").header("Authorization", "Bearer " + ownerToken), "{\"password\":\"Secret123!\"}"))
                .andExpect(status().isConflict());
        mvc.perform(get("/api/auth/two-factor").header("Authorization", "Bearer " + ownerToken))
                .andExpect(jsonPath("$.required").value(true)).andExpect(jsonPath("$.enabled").value(true));
        // Sales and warehouse staff are not offered an authenticator
        String sales = signIn(staff(Role.SALES));
        mvc.perform(post("/api/auth/two-factor/setup").header("Authorization", "Bearer " + sales)).andExpect(status().isConflict());
    }

    @Test
    void theOwnerCanResetAnotherMembersTwoFactorWhichEndsTheirSessions() throws Exception {
        String owner = enrolOwner(staff(Role.OWNER));
        String managerEmail = staff(Role.MANAGER);
        byte[] secret = enrolSignedIn(managerEmail);
        String managerToken = signInWithCode(managerEmail, secret, 1);
        long managerId = id(managerEmail);

        mvc.perform(post("/api/staff/" + managerId + "/two-factor/reset").header("Authorization", "Bearer " + managerToken))
                .andExpect(status().isForbidden());
        String list = mvc.perform(get("/api/staff/two-factor").header("Authorization", "Bearer " + owner))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<Integer>>read(list, "$")).contains((int) managerId);

        mvc.perform(post("/api/staff/" + managerId + "/two-factor/reset").header("Authorization", "Bearer " + owner))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + managerToken)).andExpect(status().isUnauthorized());
        assertThat(audited("staff.two-factor", null)).isTrue();
        login(managerEmail).andExpect(jsonPath("$.token").exists());
        // Nothing left to reset, and nobody resets their own
        mvc.perform(post("/api/staff/" + managerId + "/two-factor/reset").header("Authorization", "Bearer " + owner))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/staff/" + JsonPath.read(mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + owner))
                        .andReturn().getResponse().getContentAsString(), "$.user.id") + "/two-factor/reset")
                .header("Authorization", "Bearer " + owner)).andExpect(status().isConflict());
    }

    @Test
    void anEnrolmentChallengeOnlyConfirmsTheSetupItStartedAndAConfirmedOneCannotBeReplaced() throws Exception {
        String email = staff(Role.OWNER);
        String challenge = JsonPath.read(login(email).andReturn().getResponse().getContentAsString(), "$.challenge");
        String mine = mvc.perform(json(post("/api/auth/login/two-factor/setup"), "{\"challenge\":\"" + challenge + "\"}"))
                .andReturn().getResponse().getContentAsString();
        // Someone else with the same password step starts another setup, which replaces the pending secret
        String theirs = mvc.perform(json(post("/api/auth/login/two-factor/setup"), "{\"challenge\":\"" + challenge + "\"}"))
                .andReturn().getResponse().getContentAsString();
        byte[] mySecret = base32(JsonPath.read(mine, "$.secret"));
        byte[] theirSecret = base32(JsonPath.read(theirs, "$.secret"));
        // Neither challenge confirms the other setup's secret
        complete(JsonPath.read(mine, "$.challenge"), code(mySecret, 0), null).andExpect(status().isUnauthorized());
        complete(JsonPath.read(mine, "$.challenge"), code(theirSecret, 0), null).andExpect(status().isUnauthorized());
        complete(JsonPath.read(theirs, "$.challenge"), code(theirSecret, 0), null).andExpect(status().isOk());
        // Once on, no further setup can overwrite the authenticator
        mvc.perform(json(post("/api/auth/login/two-factor/setup"), "{\"challenge\":\"" + challenge + "\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void promotionToOwnerEndsSessionsOpenedWithThePasswordAlone() throws Exception {
        String owner = enrolOwner(staff(Role.OWNER));
        String managerEmail = staff(Role.MANAGER);
        MvcResult passwordOnly = login(managerEmail).andExpect(jsonPath("$.token").exists()).andReturn();
        String managerToken = JsonPath.read(passwordOnly.getResponse().getContentAsString(), "$.token");
        String cookie = refreshCookie(passwordOnly);
        long managerId = id(managerEmail);

        mvc.perform(json(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/staff/" + managerId + "/role")
                .header("Authorization", "Bearer " + owner), "{\"role\":\"OWNER\"}")).andExpect(status().isOk());

        // Neither the access token nor the refresh cookie of the password-only session gives owner access
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + managerToken)).andExpect(status().isUnauthorized());
        refresh(cookie).andExpect(status().isUnauthorized());
        assertThat(audited("security.session", managerEmail)).isTrue();
        // The new owner signs in again and has to set up an authenticator first
        login(managerEmail).andExpect(jsonPath("$.twoFactor").value("ENROL"));
    }

    @Test
    void sessionsOpenedWithASecondFactorSurviveThePromotion() throws Exception {
        String owner = enrolOwner(staff(Role.OWNER));
        String managerEmail = staff(Role.MANAGER);
        byte[] secret = enrolSignedIn(managerEmail);
        String withCode = signInWithCode(managerEmail, secret, 1);
        mvc.perform(json(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/staff/" + id(managerEmail) + "/role")
                .header("Authorization", "Bearer " + owner), "{\"role\":\"OWNER\"}")).andExpect(status().isOk());
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + withCode))
                .andExpect(status().isOk()).andExpect(jsonPath("$.user.role").value("OWNER"));
    }

    @Test
    void anOwnerSessionWithoutASecondFactorIsRefusedHoweverTheRoleChanged() throws Exception {
        String email = staff(Role.MANAGER);
        MvcResult passwordOnly = login(email).andExpect(jsonPath("$.token").exists()).andReturn();
        String token = JsonPath.read(passwordOnly.getResponse().getContentAsString(), "$.token");
        // The role changes behind the application's back (for example directly in the database)
        jdbc.update("update users set role = 'OWNER' where id = ?", id(email));
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
        refresh(refreshCookie(passwordOnly)).andExpect(status().isUnauthorized());
    }

    // --- helpers

    private ResultActions refresh(String cookie) throws Exception {
        return mvc.perform(post("/api/auth/session/refresh").header("X-Requested-By", "depotly")
                .cookie(new jakarta.servlet.http.Cookie("__Host-depotly-refresh", cookie)));
    }

    private static String refreshCookie(MvcResult result) {
        String header = result.getResponse().getHeader("Set-Cookie");
        assertThat(header).startsWith("__Host-depotly-refresh=");
        return header.substring("__Host-depotly-refresh=".length(), header.indexOf(';'));
    }

    private void at(Instant instant) {
        twoFactorService.useClock(Clock.fixed(instant, ZoneOffset.UTC));
    }

    /** The code for NOW plus a number of 30-second steps. */
    private static String code(byte[] secret, int stepsAfterNow) {
        return Totp.code(secret, Totp.step(NOW) + stepsAfterNow);
    }

    private String staff(Role role) {
        String email = "tf-" + UUID.randomUUID() + "@shop.test";
        created.add(userService.create(new CreateUserRequest("Tara", "Factor", email, null, PASSWORD, role)).id());
        return email;
    }

    private long id(String email) {
        return created.stream().filter(i -> userService.findActive(i).getEmail().equals(email)).findFirst().orElseThrow();
    }

    private ResultActions login(String email) throws Exception {
        return mvc.perform(json(post("/api/auth/login"), "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, PASSWORD)));
    }

    private String challenge(String email) throws Exception {
        return JsonPath.read(login(email).andExpect(jsonPath("$.twoFactor").value("CODE"))
                .andReturn().getResponse().getContentAsString(), "$.challenge");
    }

    private String signIn(String email) throws Exception {
        return JsonPath.read(login(email).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.token");
    }

    private String signInWithCode(String email, byte[] secret, int step) throws Exception {
        return JsonPath.read(complete(challenge(email), code(secret, step), null).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.token");
    }

    private ResultActions complete(String challenge, String code, String recoveryCode) throws Exception {
        StringBuilder body = new StringBuilder("{\"challenge\":\"" + challenge + "\"");
        if (code != null) body.append(",\"code\":\"").append(code).append('"');
        if (recoveryCode != null) body.append(",\"recoveryCode\":\"").append(recoveryCode).append('"');
        return mvc.perform(json(post("/api/auth/login/two-factor"), body + "}"));
    }

    private byte[] setUp(String token) throws Exception {
        String setup = mvc.perform(post("/api/auth/two-factor/setup").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return base32(JsonPath.read(setup, "$.secret"));
    }

    private List<String> confirm(String token, byte[] secret) throws Exception {
        String body = mvc.perform(json(post("/api/auth/two-factor/confirm").header("Authorization", "Bearer " + token),
                "{\"code\":\"" + code(secret, 0) + "\"}")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.recoveryCodes");
    }

    /** A manager turns on two-step sign-in from their account; the code of NOW's step is used up. */
    private byte[] enrolSignedIn(String email) throws Exception {
        String token = signIn(email);
        byte[] secret = setUp(token);
        assertThat(confirm(token, secret)).hasSize(10).doesNotHaveDuplicates()
                .allMatch(c -> c.matches("[a-z2-9]{4}(-[a-z2-9]{4}){3}"));
        return secret;
    }

    /** An owner goes through the required setup at sign-in and gets an access token. */
    private String enrolOwner(String email) throws Exception {
        String challenge = JsonPath.read(login(email).andReturn().getResponse().getContentAsString(), "$.challenge");
        String setup = mvc.perform(json(post("/api/auth/login/two-factor/setup"), "{\"challenge\":\"" + challenge + "\"}"))
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(complete(JsonPath.read(setup, "$.challenge"), code(base32(JsonPath.read(setup, "$.secret")), 0), null)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.token");
    }

    private boolean audited(String action, String email) {
        return auditLogs.findAll().stream().anyMatch(a -> a.getAction().equals(action)
                && (email == null || created.stream().anyMatch(i -> i.equals(a.getEntityId()) && userService.findActive(i).getEmail().equals(email))));
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder json(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static byte[] base32(String text) {
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int buffer = 0;
        int bits = 0;
        for (char c : text.toCharArray()) {
            buffer = (buffer << 5) | alphabet.indexOf(c);
            bits += 5;
            if (bits >= 8) {
                out.write((buffer >> (bits - 8)) & 0xff);
                bits -= 8;
            }
        }
        return out.toByteArray();
    }
}
