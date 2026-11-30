package com.araskos.ecommerce.assistant;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * Settings of the in-app assistant (environment variables in application.properties). API keys are read
 * from the environment only: they are never stored in the database, never logged and never sent to the
 * browser, which is why {@link #toString()} of each provider leaves them out.
 */
@ConfigurationProperties("app.assistant")
public record AssistantProperties(
        /* Kill switch: false turns the assistant off even when providers are configured */
        @DefaultValue("true") boolean enabled,
        /* "provider:model" offered first in the picker; the first configured model when empty */
        String defaultModel,
        /* Model calls per question (each may run tools); the answer stops with a notice after the last */
        @DefaultValue("4") int maxSteps,
        @DefaultValue("8") int maxToolCalls,
        @DefaultValue("4096") int maxOutputTokens,
        /* Input plus output tokens per person and day (UTC), and for everyone together */
        @DefaultValue("200000") long dailyTokensPerUser,
        @DefaultValue("2000000") long dailyTokensTotal,
        @DefaultValue("6") int requestsPerMinute,
        @DefaultValue("1000") int maxQuestionChars,
        @DefaultValue("8000") int maxHistoryChars,
        @DefaultValue("12000") int maxToolResultChars,
        @DefaultValue("90") int timeoutSeconds,
        /* Questions answered at the same time by one instance */
        @DefaultValue("4") int concurrency,
        @DefaultValue Anthropic anthropic,
        @DefaultValue OpenAi openai,
        @DefaultValue Ollama ollama,
        @DefaultValue Compatible compatible,
        @DefaultValue Guard guard) {

    /**
     * Keeping the assistant to its job. {@code scopeCheck}: "auto" runs the topic check when a cheap model
     * (Haiku, mini, nano, flash, lite, small) or {@code scopeModel} is configured, "true" always (with the
     * default model when no cheap one is), "false" never. After {@code refusalLimit} refused or blocked
     * questions within {@code refusalWindowMinutes} the assistant pauses for that person for
     * {@code pauseMinutes}. Only the person's own last {@code maxHistoryQuestions} questions are taken as context.
     */
    public record Guard(@DefaultValue("auto") String scopeCheck,
                        String scopeModel,
                        @DefaultValue("5") int refusalLimit,
                        @DefaultValue("10") int refusalWindowMinutes,
                        @DefaultValue("15") int pauseMinutes,
                        @DefaultValue("6") int maxHistoryQuestions) {
    }

    public record Anthropic(String apiKey,
                            @DefaultValue("https://api.anthropic.com") String baseUrl,
                            @DefaultValue("claude-opus-5-5,claude-sonnet-5-5,claude-haiku-5-5") List<String> models,
                            @DefaultValue("low") String effort,
                            @DefaultValue("true") boolean fallbacks) {
        public boolean configured() {
            return hasText(apiKey);
        }

        @Override
        public String toString() {
            return "Anthropic[configured=%s, models=%s]".formatted(configured(), models);
        }
    }

    public record OpenAi(String apiKey,
                         @DefaultValue("https://api.openai.com/v1") String baseUrl,
                         List<String> models) {
        public boolean configured() {
            return hasText(apiKey);
        }

        @Override
        public String toString() {
            return "OpenAi[configured=%s, models=%s]".formatted(configured(), models);
        }
    }

    public record Ollama(String baseUrl, String apiKey,
                         @DefaultValue("qwen3") List<String> models) {
        public boolean configured() {
            return hasText(baseUrl);
        }

        @Override
        public String toString() {
            return "Ollama[configured=%s, models=%s]".formatted(configured(), models);
        }
    }

    public record Compatible(String baseUrl, String apiKey, List<String> models,
                             @DefaultValue("OpenAI-compatible") String label) {
        public boolean configured() {
            return hasText(baseUrl);
        }

        @Override
        public String toString() {
            return "Compatible[configured=%s, label=%s, models=%s]".formatted(configured(), label, models);
        }
    }

    static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
