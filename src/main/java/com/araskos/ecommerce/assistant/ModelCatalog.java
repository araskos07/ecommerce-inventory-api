package com.araskos.ecommerce.assistant;

import com.araskos.ecommerce.assistant.provider.AnthropicProvider;
import com.araskos.ecommerce.assistant.provider.ChatProvider;
import com.araskos.ecommerce.assistant.provider.HttpTransport;
import com.araskos.ecommerce.assistant.provider.OllamaProvider;
import com.araskos.ecommerce.assistant.provider.OpenAiProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The providers and models the owner configured. The assistant exists only when at least one model is
 * available, the kill switch is on and the app is not running as the public demo (DEMO_MODE=true always
 * turns it off, whatever keys are set).
 */
@Component
public class ModelCatalog {

    private static final Logger log = LoggerFactory.getLogger(ModelCatalog.class);

    public enum State { AVAILABLE, DISABLED, NOT_CONFIGURED }

    /** One entry of the model picker. The id is "provider:model". */
    public record ModelOption(String id, String provider, String providerLabel, String model) {
    }

    public record Selected(ChatProvider provider, String model) {
    }

    private final List<ChatProvider> providers;
    private final boolean switchedOn;
    private final String defaultModel;

    public ModelCatalog(AssistantProperties properties, @Value("${app.demo-mode:false}") boolean demoMode,
                        HttpTransport transport, JsonMapper json, ObjectProvider<ChatProvider> registered) {
        Duration timeout = Duration.ofSeconds(Math.max(10, properties.timeoutSeconds()));
        List<ChatProvider> list = new ArrayList<>();
        var anthropic = properties.anthropic();
        if (anthropic.configured() && usable("Anthropic", anthropic.baseUrl(), anthropic.models())) {
            list.add(new AnthropicProvider(anthropic.apiKey().trim(), anthropic.baseUrl(), clean(anthropic.models()),
                    anthropic.effort(), anthropic.fallbacks(), timeout, transport, json));
        }
        var openai = properties.openai();
        if (openai.configured() && usable("OpenAI", openai.baseUrl(), openai.models())) {
            list.add(new OpenAiProvider("openai", "OpenAI", openai.apiKey().trim(), openai.baseUrl(), clean(openai.models()),
                    OpenAiProvider.DEFAULT_BASE_URL.equals(openai.baseUrl().trim()), timeout, transport, json));
        }
        var ollama = properties.ollama();
        if (ollama.configured() && usable("Ollama", ollama.baseUrl(), ollama.models())) {
            list.add(new OllamaProvider(ollama.apiKey(), ollama.baseUrl(), clean(ollama.models()), timeout, transport, json));
        }
        var compatible = properties.compatible();
        if (compatible.configured() && usable(compatible.label(), compatible.baseUrl(), compatible.models())) {
            list.add(new OpenAiProvider("compatible", compatible.label(), compatible.apiKey(), compatible.baseUrl(),
                    clean(compatible.models()), false, timeout, transport, json));
        }
        registered.orderedStream().forEach(list::add);
        this.providers = List.copyOf(list);
        this.switchedOn = properties.enabled() && !demoMode;
        String preferred = properties.defaultModel() == null ? "" : properties.defaultModel().trim();
        List<ModelOption> options = options();
        this.defaultModel = options.stream().map(ModelOption::id).filter(preferred::equals).findFirst()
                .orElse(options.isEmpty() ? null : options.getFirst().id());
        if (!providers.isEmpty()) {
            log.info("Assistant {}: {}", switchedOn ? "on" : demoMode ? "off in demo mode" : "switched off",
                    options.stream().map(ModelOption::id).toList());
        }
    }

    private static boolean usable(String name, String baseUrl, List<String> models) {
        if (baseUrl == null || !(baseUrl.trim().startsWith("https://") || baseUrl.trim().startsWith("http://"))) {
            log.warn("Assistant provider {} is skipped: its base URL must start with http:// or https://", name);
            return false;
        }
        if (clean(models).isEmpty()) {
            log.warn("Assistant provider {} is skipped: no models are listed for it", name);
            return false;
        }
        return true;
    }

    private static List<String> clean(List<String> models) {
        return models == null ? List.of() : models.stream().map(String::trim).filter(m -> !m.isEmpty()).distinct().toList();
    }

    public State state() {
        if (!switchedOn) {
            return State.DISABLED;
        }
        return options().isEmpty() ? State.NOT_CONFIGURED : State.AVAILABLE;
    }

    public List<ModelOption> options() {
        List<ModelOption> out = new ArrayList<>();
        for (ChatProvider p : providers) {
            for (String m : p.models()) {
                out.add(new ModelOption(p.id() + ":" + m, p.id(), p.label(), m));
            }
        }
        return out;
    }

    public String defaultModel() {
        return defaultModel;
    }

    /** The provider and model for a picker id; empty when the owner did not allow that model. */
    public Optional<Selected> find(String id) {
        if (id == null) {
            return Optional.empty();
        }
        int split = id.indexOf(':');
        if (split <= 0) {
            return Optional.empty();
        }
        String providerId = id.substring(0, split);
        String model = id.substring(split + 1);
        return providers.stream().filter(p -> p.id().equals(providerId) && p.models().contains(model))
                .findFirst().map(p -> new Selected(p, model));
    }
}
