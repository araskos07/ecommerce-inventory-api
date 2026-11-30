package com.araskos.ecommerce.assistant;

import com.araskos.ecommerce.assistant.provider.CallGuard;
import com.araskos.ecommerce.assistant.provider.ChatMessage;
import com.araskos.ecommerce.assistant.provider.ChatRequest;
import com.araskos.ecommerce.assistant.provider.ChatResponse;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The optional topic check: before the real answer, one small call to the cheapest allowed model only
 * classifies the question as on or off topic. It gets no tools and must answer with exactly
 * {@code {"on_topic": true}} or {@code {"on_topic": false}}; anything else counts as off topic (fail closed).
 * Its tokens count against the same budgets.
 */
@Component
class TopicGate {

    static final int MAX_TOKENS = 512;
    private static final Pattern CHEAP = Pattern.compile("(?i)(haiku|mini|nano|flash|lite|small|tiny)");
    private static final Pattern ANSWER = Pattern.compile("^\\{\\s*\"on_topic\"\\s*:\\s*(true|false)\\s*}$");
    private static final Pattern TAGS = Pattern.compile("(?i)</?\\s*(question|earlier)\\s*>");

    /** The outcome and what the check cost. */
    record Check(boolean onTopic, String modelId, long inputTokens, long outputTokens) {
    }

    private final ModelCatalog catalog;
    private final AssistantProperties.Guard settings;

    TopicGate(ModelCatalog catalog, AssistantProperties properties) {
        this.catalog = catalog;
        this.settings = properties.guard();
    }

    /** The "provider:model" used for the check, or empty when the check is off. */
    Optional<String> modelId() {
        String mode = settings.scopeCheck() == null ? "auto" : settings.scopeCheck().trim().toLowerCase(Locale.ROOT);
        if (mode.equals("false") || mode.equals("off")) {
            return Optional.empty();
        }
        String chosen = settings.scopeModel() == null ? "" : settings.scopeModel().trim();
        if (!chosen.isEmpty() && catalog.find(chosen).isPresent()) {
            return Optional.of(chosen);
        }
        Optional<String> cheap = catalog.options().stream().map(ModelCatalog.ModelOption::id)
                .filter(id -> CHEAP.matcher(id.substring(id.indexOf(':') + 1)).find()).findFirst();
        if (cheap.isPresent() || !mode.equals("true")) {
            return cheap;
        }
        return Optional.ofNullable(catalog.defaultModel());
    }

    /** Classifies the question. Provider errors are thrown as they are; unclear answers count as off topic. */
    Check check(String modelId, String question, List<String> earlier, CallGuard guard, long[] estimate) {
        ModelCatalog.Selected selected = catalog.find(modelId).orElseThrow();
        StringBuilder data = new StringBuilder();
        if (!earlier.isEmpty()) {
            data.append("<earlier>\n");
            earlier.forEach(q -> data.append(strip(q)).append('\n'));
            data.append("</earlier>\n");
        }
        data.append("<question>\n").append(strip(question)).append("\n</question>");
        ChatRequest request = new ChatRequest(selected.model(), AssistantPrompt.SCOPE_CHECK, List.of(),
                List.of(new ChatMessage.User(data.toString())), MAX_TOKENS);
        estimate[0] = AssistantService.estimateTokens(request);
        ChatResponse response = selected.provider().chat(request, text -> { }, guard);
        boolean onTopic = response.stopReason() == ChatResponse.StopReason.END && parse(response.text());
        return new Check(onTopic, modelId, response.inputTokens(), response.outputTokens());
    }

    /** True only for exactly {"on_topic": true}. */
    static boolean parse(String text) {
        var m = ANSWER.matcher(text == null ? "" : text.strip());
        return m.matches() && m.group(1).equals("true");
    }

    // The question cannot close or open the tags it is wrapped in
    private static String strip(String text) {
        return TAGS.matcher(text).replaceAll(" ");
    }
}
