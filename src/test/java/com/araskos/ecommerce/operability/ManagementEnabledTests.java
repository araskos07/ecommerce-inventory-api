package com.araskos.ecommerce.operability;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.net.*;
import java.net.http.*;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ManagementEnabledTests {
    @Autowired Environment env;
    @Autowired org.springframework.boot.health.registry.HealthContributorRegistry health;

    @DynamicPropertySource static void managementPort(DynamicPropertyRegistry registry) throws Exception {
        try (var socket = new ServerSocket(0)) {
            int port = socket.getLocalPort();
            registry.add("management.server.port", () -> port);
        }
    }

    int status(int port, String path) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .GET().build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    @Test void onlySelectedEndpointsAreAvailableOnSeparateListener() throws Exception {
        int management = env.getRequiredProperty("local.management.port", Integer.class);
        int application = env.getRequiredProperty("local.server.port", Integer.class);
        assertThat(management).isNotEqualTo(application);
        for (String path : new String[]{"health", "health/liveness", "health/readiness", "info", "prometheus"}) {
            assertThat(status(management, "/actuator/" + path)).as(path).isEqualTo(200);
            assertThat(status(application, "/actuator/" + path)).as(path).isEqualTo(404);
        }
        for (String path : new String[]{"env", "configprops", "heapdump", "threaddump", "loggers", "beans", "mappings"}) {
            assertThat(status(management, "/actuator/" + path)).as(path).isEqualTo(404);
        }
        assertThat(status(management, "/actuator")).isEqualTo(404);
        assertThat(status(application, "/readyz")).isEqualTo(404);
        assertThat(status(application, "/api/health")).isEqualTo(200);
    }

    @Test void readinessIncludesDatabaseWithoutAffectingLiveness() throws Exception {
        var original = health.unregisterContributor("db");
        assertThat(original).isNotNull();
        health.registerContributor("db", (org.springframework.boot.health.contributor.HealthIndicator)
                () -> org.springframework.boot.health.contributor.Health.down().build());
        int management = env.getRequiredProperty("local.management.port", Integer.class);
        try {
            assertThat(status(management, "/actuator/health/readiness")).isEqualTo(503);
            assertThat(status(management, "/actuator/health/liveness")).isEqualTo(200);
        } finally {
            health.unregisterContributor("db");
            health.registerContributor("db", original);
        }
    }
}
