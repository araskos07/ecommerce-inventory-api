package com.araskos.ecommerce.assistant.provider;

import tools.jackson.databind.JsonNode;

/** A tool offered to the model: its name, when to use it, and the JSON schema of its arguments. */
public record ToolSpec(String name, String description, JsonNode schema) {
}
