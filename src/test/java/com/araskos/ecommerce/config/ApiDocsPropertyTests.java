package com.araskos.ecommerce.config;

import jakarta.servlet.Filter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.env.PropertiesPropertySourceLoader;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.FileSystemResource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Swagger UI and the API description exist only when the property turns them on. */
@SpringBootTest(properties = {"springdoc.api-docs.enabled=false", "springdoc.swagger-ui.enabled=false"})
class ApiDocsPropertyTests {

    @Autowired
    private WebApplicationContext context;

    @Test
    void switchedOffTheDescriptionAndTheUiAreNotServed() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
        mvc.perform(get("/v3/api-docs")).andExpect(status().isNotFound());
        mvc.perform(get("/swagger-ui.html")).andExpect(status().isNotFound());
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isNotFound());
    }

    @Test
    void defaultIsOnInTheDemoAndOffOtherwiseUnlessExplicitlyEnabled() throws Exception {
        assertThat(resolve(Map.of("DEMO_MODE", "true"))).isEqualTo("true");
        assertThat(resolve(Map.of("DEMO_MODE", "false"))).isEqualTo("false");
        assertThat(resolve(Map.of())).isEqualTo("false");
        assertThat(resolve(Map.of("DEMO_MODE", "false", "API_DOCS_ENABLED", "true"))).isEqualTo("true");
        assertThat(resolve(Map.of("DEMO_MODE", "true", "API_DOCS_ENABLED", "false"))).isEqualTo("false");
    }

    /** Reads the production properties file and resolves the settings for the given environment. */
    private static String resolve(Map<String, Object> env) throws Exception {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().addFirst(new MapPropertySource("env", env));
        new PropertiesPropertySourceLoader().load("main",
                        new FileSystemResource("src/main/resources/application.properties"))
                .forEach(environment.getPropertySources()::addLast);
        String docs = environment.getProperty("springdoc.api-docs.enabled");
        assertThat(environment.getProperty("springdoc.swagger-ui.enabled")).isEqualTo(docs);
        return docs;
    }
}
