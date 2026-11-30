package com.araskos.ecommerce.assistant.provider;

import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Sends a JSON POST to a model provider and hands every line of the (streamed) answer to {@code lines} as it
 * arrives. An error status ends in {@link ProviderException}. Kept small so tests can replay recorded answers
 * without any network.
 */
public interface HttpTransport {

    void post(URI uri, Map<String, String> headers, String body, Duration timeout, CallGuard guard,
              Consumer<String> lines);
}
