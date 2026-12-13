package org.example.core.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.example.core.domain.Fixtures.assertCode;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class ModelReplyTest {

    private static final Usage USAGE = new Usage(10, 5, 15);

    @Test
    void replyWithoutUsageIsMdl002() {
        assertCode("CORE-MDL-002", () -> new ModelReply("итог", List.of(), null, "stop", "m"));
    }

    @Test
    void missingTextAndCallsBecomeEmpty() {
        ModelReply reply = new ModelReply(null, null, USAGE, "stop", "m");

        assertThat(reply.text()).isEmpty();
        assertThat(reply.calls()).isEmpty();
    }

    @Test
    void toolCallIdMustNotBeEmpty() {
        assertThatThrownBy(() -> new ToolCall("", "wardrobe_search", "{}", Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ToolCall(null, "wardrobe_search", "{}", Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void argumentsRawIsKeptVerbatimAndNonObjectGivesNullArguments() {
        ToolCall call = new ToolCall("call_a1", "wardrobe_search", "[1, 2]", null);

        assertThat(call.argumentsRaw()).isEqualTo("[1, 2]");
        assertThat(call.arguments()).isNull();
    }

    @Test
    void negativeUsageIsRejected() {
        assertThatThrownBy(() -> new Usage(-1, 0, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
