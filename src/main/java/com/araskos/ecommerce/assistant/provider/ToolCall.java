package com.araskos.ecommerce.assistant.provider;

import tools.jackson.databind.JsonNode;

/**
 * A tool the model asked to run. {@code arguments} is null when the model sent something that is not a JSON
 * object; {@code rawArguments} keeps the text as received, so the model can be told what was wrong with it.
 */
public record ToolCall(String id, String name, JsonNode arguments, String rawArguments) {
}
