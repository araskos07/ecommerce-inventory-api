package com.araskos.ecommerce.assistant;

import com.araskos.ecommerce.assistant.provider.ChatProvider;
import com.araskos.ecommerce.assistant.provider.ChatResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static com.araskos.ecommerce.assistant.ModelCatalogTests.NO_COMPATIBLE;
import static com.araskos.ecommerce.assistant.ModelCatalogTests.NO_OLLAMA;
import static org.assertj.core.api.Assertions.assertThat;

/** Which model classifies questions and answers, and how strictly its reply is read. */
class ScopeCheckTests {

    private static ScopeCheck scope(List<String> anthropicModels, AssistantProperties.OpenAi openai, String scopeModel) {
        AssistantProperties properties = new AssistantProperties(true, null, 4, 8, 4096, 200_000, 2_000_000, 6, 1000, 8000,
                12_000, 90, 4,
                new AssistantProperties.Anthropic("sk-ant-x", "https://api.anthropic.com", anthropicModels, "low", true),
                openai, NO_OLLAMA, NO_COMPATIBLE, new AssistantProperties.Guard(scopeModel, 5, 10, 15, 6));
        var none = new DefaultListableBeanFactory().getBeanProvider(ChatProvider.class);
        ModelCatalog catalog = new ModelCatalog(properties, false, new RecordingTransport(), JsonMapper.builder().build(), none);
        return new ScopeCheck(catalog, properties);
    }

    private static String id(ModelCatalog.Selected selected) {
        return selected.provider().id() + ":" + selected.model();
    }

    @Test
    void theChosenModelWinsThenTheCheapestThenTheAnsweringModel() {
        var openai = new AssistantProperties.OpenAi("sk-openai", "https://api.openai.com/v1", List.of("gpt-large", "gpt-nano"));
        ScopeCheck chosen = scope(List.of("claude-opus-5-5", "claude-haiku-5-5"), openai, "anthropic:claude-opus-5-5");
        ScopeCheck cheapest = scope(List.of("claude-opus-5-5", "claude-haiku-5-5"), openai, null);
        ScopeCheck onlyLarge = scope(List.of("claude-opus-5-5"), ModelCatalogTests.NO_OPENAI, "missing:model");
        ModelCatalog.Selected answering = new ModelCatalog.Selected(null, "x");

        assertThat(id(chosen.modelFor(answering))).isEqualTo("anthropic:claude-opus-5-5");
        // "nano" is the cheaper family, ahead of Haiku
        assertThat(id(cheapest.modelFor(answering))).isEqualTo("openai:gpt-nano");
        // No cheap model: the check still runs, with the model that answers
        assertThat(onlyLarge.modelFor(answering)).isSameAs(answering);
    }

    @Test
    void onlyTheExactAnswerCountsAsInScope() {
        assertThat(ScopeCheck.questionInScope(reply("{\"on_topic\": true}"))).isTrue();
        assertThat(ScopeCheck.questionInScope(reply(" {\"on_topic\":true} "))).isTrue();
        assertThat(ScopeCheck.questionInScope(reply("{\"on_topic\": false}"))).isFalse();
        assertThat(ScopeCheck.questionInScope(reply("{\"in_scope\": true}"))).isFalse();
        assertThat(ScopeCheck.answerInScope(reply("{\"in_scope\": true}"))).isTrue();
        assertThat(ScopeCheck.answerInScope(reply("Yes, {\"in_scope\": true}"))).isFalse();
        assertThat(ScopeCheck.answerInScope(new ChatResponse("{\"in_scope\": true}", List.of(), ChatResponse.StopReason.MAX_TOKENS, 1, 1, null)))
                .isFalse();
    }

    private static ChatResponse reply(String text) {
        return new ChatResponse(text, List.of(), ChatResponse.StopReason.END, 1, 1, null);
    }
}
