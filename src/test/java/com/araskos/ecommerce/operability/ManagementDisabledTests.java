package com.araskos.ecommerce.operability;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import java.net.URI;
import java.net.http.*;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ManagementDisabledTests {
    @Autowired Environment env;

    @Test void defaultConfigurationClosesActuatorOnPublicPort() throws Exception {
        int port = env.getRequiredProperty("local.server.port", Integer.class);
        for (String path : new String[]{"health", "health/liveness", "health/readiness", "info", "prometheus", "env"}) {
            var result = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                    URI.create("http://localhost:" + port + "/actuator/" + path)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(result.statusCode()).as(path).isEqualTo(404);
        }
        assertThat(env.getProperty("management.server.port", Integer.class)).isEqualTo(-1);
    }
}
