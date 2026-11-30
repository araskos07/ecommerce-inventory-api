package com.araskos.ecommerce.assistant;

import com.araskos.ecommerce.assistant.provider.ChatProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** When the assistant exists, and which models it offers. */
class ModelCatalogTests {

    static AssistantProperties properties(boolean enabled, String defaultModel, AssistantProperties.Anthropic anthropic,
                                          AssistantProperties.OpenAi openai, AssistantProperties.Ollama ollama,
                                          AssistantProperties.Compatible compatible) {
        return new AssistantProperties(enabled, defaultModel, 4, 8, 4096, 200_000, 2_000_000, 6, 1000, 8000, 12_000, 90, 4,
                anthropic, openai, ollama, compatible, new AssistantProperties.Guard("auto", null, 5, 10, 15, 6));
    }

    static AssistantProperties.Anthropic anthropic(String key) {
        return new AssistantProperties.Anthropic(key, "https://api.anthropic.com",
                List.of("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5"), "low", true);
    }

    static final AssistantProperties.OpenAi NO_OPENAI = new AssistantProperties.OpenAi(null, "https://api.openai.com/v1", List.of());
    static final AssistantProperties.Ollama NO_OLLAMA = new AssistantProperties.Ollama(null, null, List.of("qwen3"));
    static final AssistantProperties.Compatible NO_COMPATIBLE = new AssistantProperties.Compatible(null, null, List.of(), "OpenAI-compatible");

    private static ModelCatalog catalog(AssistantProperties properties, boolean demo) {
        var none = new DefaultListableBeanFactory().getBeanProvider(ChatProvider.class);
        return new ModelCatalog(properties, demo, new RecordingTransport(), JsonMapper.builder().build(), none);
    }

    @Test
    void withoutAnyKeyOrEndpointTheAssistantDoesNotExist() {
        ModelCatalog catalog = catalog(properties(true, null, anthropic(""), NO_OPENAI, NO_OLLAMA, NO_COMPATIBLE), false);
        assertThat(catalog.state()).isEqualTo(ModelCatalog.State.NOT_CONFIGURED);
        assertThat(catalog.options()).isEmpty();
        assertThat(catalog.defaultModel()).isNull();
    }

    @Test
    void eachConfiguredProviderOffersItsAllowedModels() {
        ModelCatalog catalog = catalog(properties(true, "ollama:qwen3", anthropic("sk-ant-x"),
                new AssistantProperties.OpenAi("sk-openai", "https://api.openai.com/v1", List.of("gpt-a", " gpt-b ", "")),
                new AssistantProperties.Ollama("http://localhost:11434", null, List.of("qwen3")),
                new AssistantProperties.Compatible("http://localhost:1234/v1", null, List.of("local-model"), "LM Studio")), false);
        assertThat(catalog.state()).isEqualTo(ModelCatalog.State.AVAILABLE);
        assertThat(catalog.options()).extracting(ModelCatalog.ModelOption::id).containsExactly(
                "anthropic:claude-opus-5-5", "anthropic:claude-sonnet-5-5", "anthropic:claude-haiku-5-5",
                "openai:gpt-a", "openai:gpt-b", "ollama:qwen3", "compatible:local-model");
        assertThat(catalog.options()).filteredOn(o -> o.provider().equals("compatible"))
                .extracting(ModelCatalog.ModelOption::providerLabel).containsExactly("LM Studio");
        assertThat(catalog.defaultModel()).isEqualTo("ollama:qwen3");
        assertThat(catalog.find("openai:gpt-b")).isPresent();
        assertThat(catalog.find("openai:gpt-unlisted")).isEmpty();
        assertThat(catalog.find("anthropic")).isEmpty();
        assertThat(catalog.find(null)).isEmpty();
    }

    @Test
    void theFirstModelIsTheDefaultWhenNoneIsChosen() {
        ModelCatalog catalog = catalog(properties(true, "missing:model", anthropic("sk-ant-x"), NO_OPENAI, NO_OLLAMA, NO_COMPATIBLE), false);
        assertThat(catalog.defaultModel()).isEqualTo("anthropic:claude-opus-5-5");
    }

    @Test
    void providersWithoutModelsOrWithABadAddressAreSkipped() {
        ModelCatalog catalog = catalog(properties(true, null, anthropic(""),
                new AssistantProperties.OpenAi("sk-openai", "https://api.openai.com/v1", List.of()),
                new AssistantProperties.Ollama("localhost:11434", null, List.of("qwen3")),
                NO_COMPATIBLE), false);
        assertThat(catalog.state()).isEqualTo(ModelCatalog.State.NOT_CONFIGURED);
    }

    @Test
    void theKillSwitchAndDemoModeTurnItOffWhateverKeysAreSet() {
        assertThat(catalog(properties(false, null, anthropic("sk-ant-x"), NO_OPENAI, NO_OLLAMA, NO_COMPATIBLE), false).state())
                .isEqualTo(ModelCatalog.State.DISABLED);
        assertThat(catalog(properties(true, null, anthropic("sk-ant-x"), NO_OPENAI, NO_OLLAMA, NO_COMPATIBLE), true).state())
                .isEqualTo(ModelCatalog.State.DISABLED);
    }

    @Test
    void settingsNeverPrintTheirKeys() {
        AssistantProperties p = properties(true, null, anthropic("sk-ant-PRINTME"),
                new AssistantProperties.OpenAi("sk-openai-PRINTME", "https://api.openai.com/v1", List.of("m")),
                new AssistantProperties.Ollama("http://localhost:11434", "ollama-PRINTME", List.of("qwen3")),
                new AssistantProperties.Compatible("http://localhost:1234/v1", "compat-PRINTME", List.of("m"), "X"));
        assertThat(p.toString()).doesNotContain("PRINTME");
    }
}
