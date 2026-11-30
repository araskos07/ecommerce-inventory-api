package com.araskos.ecommerce.assistant;

import com.araskos.ecommerce.assistant.provider.ChatMessage;
import com.araskos.ecommerce.assistant.provider.ChatRequest;
import com.araskos.ecommerce.assistant.provider.ChatResponse;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.regex.Pattern;

/**
 * The two scope classifications, each a small call without tools: before answering, the question together
 * with the person's earlier questions; after answering, the finished answer. They always run. The model is
 * {@code ASSISTANT_SCOPE_MODEL} when set, otherwise the cheapest configured model (one named Haiku, nano,
 * mini, flash, lite, small or tiny), otherwise the model answering the question. The reply must be exactly
 * the expected JSON; anything else counts as out of scope (fail closed).
 */
@Component
class ScopeCheck {

    static final int MAX_TOKENS = 512;
    // Cheaper model families first
    private static final List<Pattern> CHEAP = List.of(Pattern.compile("(?i)nano|tiny"), Pattern.compile("(?i)haiku|mini|flash|lite|small"));
    private static final Pattern QUESTION_ANSWER = Pattern.compile("^\\{\\s*\"on_topic\"\\s*:\\s*(true|false)\\s*}$");
    private static final Pattern ANSWER_ANSWER = Pattern.compile("^\\{\\s*\"in_scope\"\\s*:\\s*(true|false)\\s*}$");
    private static final Pattern TAGS = Pattern.compile("(?i)<\\s*/?\\s*(question|reply)\\s*>");

    private final ModelCatalog catalog;
    private final AssistantProperties.Guard settings;

    ScopeCheck(ModelCatalog catalog, AssistantProperties properties) {
        this.catalog = catalog;
        this.settings = properties.guard();
    }

    /** The model for the checks of a question answered by {@code answering}. */
    ModelCatalog.Selected modelFor(ModelCatalog.Selected answering) {
        String chosen = settings.scopeModel() == null ? "" : settings.scopeModel().trim();
        if (!chosen.isEmpty()) {
            var configured = catalog.find(chosen);
            if (configured.isPresent()) {
                return configured.get();
            }
        }
        for (Pattern cheap : CHEAP) {
            var found = catalog.options().stream().filter(o -> cheap.matcher(o.model()).find()).findFirst();
            if (found.isPresent()) {
                return catalog.find(found.get().id()).orElseThrow();
            }
        }
        return answering;
    }

    /** The question check: earlier questions and the new one as one piece of text. */
    ChatRequest questionRequest(String model, List<String> earlier, String question) {
        StringBuilder data = new StringBuilder("<question>\n");
        if (!earlier.isEmpty()) {
            data.append("Earlier questions:\n");
            earlier.forEach(q -> data.append("- ").append(strip(q)).append('\n'));
            data.append("New question:\n");
        }
        data.append(strip(question)).append("\n</question>");
        return new ChatRequest(model, AssistantPrompt.SCOPE_CHECK, List.of(), List.of(new ChatMessage.User(data.toString())), MAX_TOKENS);
    }

    ChatRequest answerRequest(String model, String question, String answer) {
        String data = "<question>\n" + strip(question) + "\n</question>\n<reply>\n" + strip(answer) + "\n</reply>";
        return new ChatRequest(model, AssistantPrompt.ANSWER_CHECK, List.of(), List.of(new ChatMessage.User(data)), MAX_TOKENS);
    }

    static boolean questionInScope(ChatResponse response) {
        return yes(response, QUESTION_ANSWER);
    }

    static boolean answerInScope(ChatResponse response) {
        return yes(response, ANSWER_ANSWER);
    }

    private static boolean yes(ChatResponse response, Pattern expected) {
        if (response.stopReason() != ChatResponse.StopReason.END || !response.toolCalls().isEmpty()) {
            return false;
        }
        var m = expected.matcher(response.text().strip());
        return m.matches() && m.group(1).equals("true");
    }

    // The text cannot close or open the tags it is wrapped in
    private static String strip(String text) {
        return TAGS.matcher(text).replaceAll(" ");
    }
}
