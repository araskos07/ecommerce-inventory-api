package com.araskos.ecommerce.assistant.provider;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The real transport against a stand-in server on the loopback address (no model provider is contacted):
 * lines arrive as they are sent, and an error answer that repeats the key is logged without it.
 */
@ExtendWith(OutputCaptureExtension.class)
class JdkHttpTransportTests {

    private static final String KEY = "sk-ant-api03-LOOPBACKSECRET0123456789";

    private HttpServer server;
    private final AtomicReference<String> receivedKey = new AtomicReference<>();

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/ok", exchange -> {
            receivedKey.set(exchange.getRequestHeaders().getFirst("x-api-key"));
            byte[] body = "data: one\n\ndata: two\n".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.createContext("/denied", exchange -> {
            byte[] body = ("{\"type\":\"error\",\"error\":{\"type\":\"authentication_error\",\"message\":\"invalid x-api-key "
                    + KEY + "\"}}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(401, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path);
    }

    @Test
    void streamsLinesAndSendsTheKeyOnlyAsAHeader() {
        List<String> lines = new ArrayList<>();
        new JdkHttpTransport().post(uri("/ok"), Map.of("x-api-key", KEY), "{}", Duration.ofSeconds(10), new CallGuard(), lines::add);
        assertThat(lines).containsExactly("data: one", "", "data: two");
        assertThat(receivedKey.get()).isEqualTo(KEY);
    }

    @Test
    void errorAnswersAreLoggedWithoutTheKey(CapturedOutput output) {
        assertThatThrownBy(() -> new JdkHttpTransport().post(uri("/denied"), Map.of("x-api-key", KEY), "{}",
                Duration.ofSeconds(10), new CallGuard(), line -> { }))
                .isInstanceOf(ProviderException.class)
                .hasMessage("The model provider did not accept the configured credentials")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain(KEY));
        assertThat(output.getAll()).contains("answered 401").doesNotContain(KEY).doesNotContain("LOOPBACKSECRET");
    }
}
