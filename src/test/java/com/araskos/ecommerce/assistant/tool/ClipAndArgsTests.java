package com.araskos.ecommerce.assistant.tool;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClipAndArgsTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void freeTextIsShortenedAndControlCharactersRemoved() {
        assertThat(Clip.text("a".repeat(500))).hasSize(Clip.FIELD + 1).endsWith("…");
        assertThat(Clip.text("line\u0000one\u001b[31m\nnext")).isEqualTo("line one [31m\nnext");
        assertThat(Clip.text(null)).isNull();
    }

    @Test
    void argumentsOutsideTheSchemaAreRefused() {
        ToolArgs args = new ToolArgs(JSON.readTree("{\"limit\":\"ten\",\"days\":400,\"from\":\"yesterday\",\"status\":\"lost\"}"));
        assertThatThrownBy(() -> args.only("limit")).isInstanceOf(ToolArgumentException.class).hasMessageContaining("Unknown argument");
        assertThatThrownBy(() -> args.integer("limit", 1, 25, 10)).hasMessageContaining("whole number");
        assertThatThrownBy(() -> args.integer("days", 1, 366, 90)).hasMessageContaining("between 1 and 366");
        assertThatThrownBy(() -> args.date("from")).hasMessageContaining("date like");
        assertThatThrownBy(() -> args.choice("status", com.araskos.ecommerce.order.OrderStatus.class))
                .hasMessageContaining("allowed values");
        assertThatThrownBy(() -> new ToolArgs(JSON.readTree("[1,2]"))).isInstanceOf(ToolArgumentException.class);
        assertThat(new ToolArgs(JSON.readTree("{}")).integer("limit", 1, 25, 10)).isEqualTo(10);
    }
}
