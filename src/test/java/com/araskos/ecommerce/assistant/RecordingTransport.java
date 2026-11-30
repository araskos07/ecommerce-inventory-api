package com.araskos.ecommerce.assistant;

import com.araskos.ecommerce.assistant.provider.CallGuard;
import com.araskos.ecommerce.assistant.provider.HttpTransport;
import com.araskos.ecommerce.assistant.provider.ProviderException;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Replays recorded provider answers and keeps every request it was given. No network is used. */
public class RecordingTransport implements HttpTransport {

    public record Sent(URI uri, Map<String, String> headers, String body) {
    }

    private final List<Sent> sent = new ArrayList<>();
    private final List<Object> answers = new ArrayList<>();

    /** Queues a recorded answer (a file under src/test/resources/assistant) or an error status. */
    public synchronized RecordingTransport answer(String resource) {
        answers.add(resource);
        return this;
    }

    public synchronized RecordingTransport fail(int status) {
        answers.add(status);
        return this;
    }

    public synchronized List<Sent> sent() {
        return List.copyOf(sent);
    }

    public synchronized void reset() {
        sent.clear();
        answers.clear();
    }

    @Override
    public void post(URI uri, Map<String, String> headers, String body, Duration timeout, CallGuard guard,
                     Consumer<String> lines) {
        Object next;
        synchronized (this) {
            sent.add(new Sent(uri, new LinkedHashMap<>(headers), body));
            if (answers.isEmpty()) {
                throw new IllegalStateException("No recorded answer left for " + uri);
            }
            next = answers.removeFirst();
        }
        if (next instanceof Integer status) {
            throw ProviderException.forStatus(status);
        }
        Arrays.stream(read((String) next).split("\\r?\\n", -1)).forEach(line -> {
            guard.check();
            lines.accept(line);
        });
    }

    static String read(String resource) {
        try (InputStream in = RecordingTransport.class.getResourceAsStream("/assistant/" + resource)) {
            if (in == null) {
                throw new IllegalArgumentException("Missing recorded answer " + resource);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
