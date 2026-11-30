package com.araskos.ecommerce.assistant.provider;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The real transport, on the JDK's HTTP client. Error answers are logged with their status and a short,
 * redacted excerpt (every header value sent, such as the API key, is removed from it first); the request
 * body, headers and the person's question are never logged.
 */
public class JdkHttpTransport implements HttpTransport {

    private static final Logger log = LoggerFactory.getLogger(JdkHttpTransport.class);

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    @Override
    public void post(URI uri, Map<String, String> headers, String body, Duration timeout, CallGuard guard,
                     Consumer<String> lines) {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        headers.forEach(request::header);
        CompletableFuture<HttpResponse<Stream<String>>> pending =
                client.sendAsync(request.build(), HttpResponse.BodyHandlers.ofLines());
        guard.onCancel(() -> pending.cancel(true));
        HttpResponse<Stream<String>> response;
        try {
            response = pending.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ProviderException(0, "The answer was stopped", false);
        } catch (CancellationException e) {
            throw new ProviderException(0, "The answer was stopped", false);
        } catch (ExecutionException e) {
            throw connectionFailure(uri, e.getCause(), guard);
        }
        try (Stream<String> stream = response.body()) {
            guard.onCancel(stream::close);
            if (response.statusCode() >= 400) {
                String excerpt = stream.limit(40).collect(Collectors.joining(" "));
                log.warn("Model provider at {} answered {}: {}", uri.getHost(), response.statusCode(),
                        Redaction.redact(excerpt, headers.values(), 300));
                throw ProviderException.forStatus(response.statusCode());
            }
            stream.forEach(line -> {
                guard.check();
                lines.accept(line);
            });
        } catch (UncheckedIOException e) {
            throw connectionFailure(uri, e.getCause(), guard);
        }
    }

    private static ProviderException connectionFailure(URI uri, Throwable cause, CallGuard guard) {
        if (guard.cancelled()) {
            return new ProviderException(0, "The answer was stopped", false);
        }
        if (cause instanceof HttpTimeoutException) {
            log.warn("Model provider at {} did not answer in time", uri.getHost());
            return new ProviderException(0, "The model provider did not answer in time", true);
        }
        log.warn("Model provider at {} could not be reached: {}", uri.getHost(),
                cause == null ? "unknown" : cause.getClass().getSimpleName());
        return new ProviderException(0, "The model provider could not be reached", true);
    }
}
