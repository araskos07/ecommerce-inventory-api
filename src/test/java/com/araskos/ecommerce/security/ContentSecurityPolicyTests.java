package com.araskos.ecommerce.security;

import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The page loads fonts, scripts and styles from this site only. */
@SpringBootTest
class ContentSecurityPolicyTests {

    @Autowired
    private WebApplicationContext context;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
    }

    @Test
    void policyNamesNoThirdPartyFontOrigins() throws Exception {
        String policy = mvc.perform(get("/index.html")).andExpect(status().isOk())
                .andReturn().getResponse().getHeader("Content-Security-Policy");
        assertThat(policy).doesNotContain("googleapis", "gstatic", "https:")
                .contains("font-src 'self'", "style-src 'self' 'unsafe-inline'", "script-src 'self'");
    }

    @Test
    void pageUsesTheSelfHostedFontsAndTheirLicence() throws Exception {
        String page = Files.readString(Path.of("src/main/resources/static/index.html"));
        assertThat(page).doesNotContain("fonts.googleapis.com", "fonts.gstatic.com").contains("/fonts/plex-sans.css");
        String css = mvc.perform(get("/fonts/plex-sans.css")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(css).contains("IBMPlexSans-Regular-Latin1.woff2", "IBMPlexSans-Bold-Latin2.woff2");
        mvc.perform(get("/fonts/IBMPlexSans-SemiBold-Latin2.woff2")).andExpect(status().isOk());
        assertThat(Path.of("src/main/resources/static/fonts/LICENSE.txt")).content().contains("SIL Open Font License");
    }
}
