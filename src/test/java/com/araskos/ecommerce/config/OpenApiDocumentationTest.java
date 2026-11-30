package com.araskos.ecommerce.config;

import com.jayway.jsonpath.JsonPath;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class OpenApiDocumentationTest {
    @Autowired
    private WebApplicationContext context;

    @Test
    void everyPublishedOperationHasExplicitDocumentationAndCommonErrors() throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
        String body = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        Map<String, Map<String, Map<String, Object>>> paths = JsonPath.read(body, "$.paths");
        assertThat(paths).isNotEmpty();
        Set<String> verbs = Set.of("get", "post", "put", "patch", "delete", "head", "options", "trace");
        paths.forEach((path, item) -> item.forEach((verb, operation) -> {
            if (!verbs.contains(verb)) {
                return;
            }
            String label = verb + " " + path;
            assertThat((List<?>) operation.get("tags")).as(label).isNotEmpty();
            assertThat((String) operation.get("summary")).as(label).isNotBlank();
            Map<?, ?> responses = (Map<?, ?>) operation.get("responses");
            for (String code : List.of("400", "401", "403", "404", "409", "429")) {
                assertThat(((Map<?, ?>) responses.get(code)).get("$ref")).as(label + " " + code)
                        .isEqualTo("#/components/responses/Error" + code);
            }
        }));
        assertThat((String) JsonPath.read(body, "$.components.securitySchemes.bearer-jwt.scheme")).isEqualTo("bearer");
        for (String code : List.of("400", "401", "403", "404", "409", "429")) {
            assertThat((String) JsonPath.read(body, "$.components.responses.Error" + code
                    + ".content['application/problem+json'].schema['$ref']")).isEqualTo("#/components/schemas/Problem");
        }

        // Springdoc can invent tags; also require explicit tags and summaries on editable controllers.
        context.getBean("requestMappingHandlerMapping", RequestMappingHandlerMapping.class)
                .getHandlerMethods().values().stream()
                .filter(handler -> handler.getBeanType().getPackageName().startsWith("com.araskos.ecommerce"))
                .filter(handler -> handler.getBeanType().getSimpleName().endsWith("Controller"))
                .filter(handler -> !Set.of("AuthController", "SecurityController", "SettingsController")
                        .contains(handler.getBeanType().getSimpleName()))
                .forEach(handler -> {
                    assertThat(handler.getBeanType().getAnnotation(Tag.class)).as(handler.toString()).isNotNull();
                    Operation annotation = handler.getMethodAnnotation(Operation.class);
                    assertThat(annotation).as(handler.toString()).isNotNull();
                    assertThat(annotation.summary()).as(handler.toString()).isNotBlank();
                });
    }
}
