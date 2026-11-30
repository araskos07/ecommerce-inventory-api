package com.araskos.ecommerce.web;

import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

/** Signs in through the real server with a forwarded-for header and reads back the address that was recorded. */
final class ClientAddressSupport {

    private ClientAddressSupport() {
    }

    static String recordedAddress(int port, JdbcTemplate jdbc, String forwardedFor) throws Exception {
        String email = "proxy-" + UUID.randomUUID().toString().substring(0, 8) + "@test.local";
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/auth/login"))
                .header("Content-Type", "application/json")
                .header("X-Forwarded-For", forwardedFor)
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"email\":\"%s\",\"password\":\"Wrong123x!\"}".formatted(email)))
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 401) {
                throw new AssertionError("Expected 401, got " + response.statusCode() + ": " + response.body());
            }
        }
        return jdbc.queryForObject("select ip_address from sign_in_attempts where email = ?", String.class, email);
    }
}
