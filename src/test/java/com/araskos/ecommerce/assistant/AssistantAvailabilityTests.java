package com.araskos.ecommerce.assistant;

import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.UserService;
import com.araskos.ecommerce.user.dto.CreateUserRequest;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Without a configured provider, and on the public demo, the assistant does not exist for anyone. */
class AssistantAvailabilityTests {

    abstract static class Base {
        @Autowired
        WebApplicationContext context;
        @Autowired
        UserService userService;

        MockMvc mvc() {
            return MockMvcBuilders.webAppContextSetup(context)
                    .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
        }

        String owner(MockMvc mvc) throws Exception {
            String email = "owner-" + UUID.randomUUID() + "@test.local";
            userService.create(new CreateUserRequest("Test", "Owner", email, null, "Secret123!", Role.OWNER));
            String response = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"email\":\"%s\",\"password\":\"Secret123!\"}".formatted(email))).andReturn().getResponse().getContentAsString();
            return JsonPath.read(response, "$.token");
        }

        void assertHidden(String reason) throws Exception {
            MockMvc mvc = mvc();
            String token = owner(mvc);
            String status = mvc.perform(get("/api/assistant/status").header("Authorization", "Bearer " + token))
                    .andReturn().getResponse().getContentAsString();
            assertThat((Boolean) JsonPath.read(status, "$.available")).isFalse();
            assertThat((String) JsonPath.read(status, "$.reason")).isEqualTo(reason);
            assertThat(status).doesNotContain("models").doesNotContain("sk-ant");
            MvcResult ask = mvc.perform(post("/api/assistant/ask").header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"Hello\"}")).andReturn();
            assertThat(ask.getResponse().getStatus()).isEqualTo(503);
            assertThat(ask.getResponse().getContentAsString()).contains("\"code\":\"" + reason + "\"");
            assertThat(ask.getRequest().isAsyncStarted()).isFalse();
        }
    }

    /** The default test configuration has no provider keys at all. */
    @Nested
    @SpringBootTest
    class WithoutProvider extends Base {
        @Test
        void statusSaysNotConfiguredAndQuestionsAreRefused() throws Exception {
            assertHidden("not_configured");
        }
    }

    @Nested
    @SpringBootTest(properties = {"app.demo-mode=true", "app.assistant.anthropic.api-key=sk-ant-demo-should-not-matter"})
    class OnThePublicDemo extends Base {
        @Test
        void demoModeTurnsItOffEvenWithAKey() throws Exception {
            assertHidden("disabled");
        }
    }

    @Nested
    @SpringBootTest(properties = {"app.assistant.enabled=false", "app.assistant.anthropic.api-key=sk-ant-off-should-not-matter"})
    class WithTheKillSwitch extends Base {
        @Test
        void theKillSwitchTurnsItOffEvenWithAKey() throws Exception {
            assertHidden("disabled");
        }
    }
}
