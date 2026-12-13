package org.example.core.domain.journal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.example.core.domain.Fixtures.NOW;
import static org.example.core.domain.Fixtures.assertCode;

import java.util.HashMap;
import java.util.Map;

import org.example.core.domain.TaskId;
import org.example.core.domain.tool.ToolClass;
import org.junit.jupiter.api.Test;

class JournalEntryTest {

    private static final TaskId TASK = new TaskId("t-42");

    private static JournalEntry.TaskReceived received(String text) {
        return new JournalEntry.TaskReceived(TASK, NOW, text, "cli:run", "u1", "core-t-42");
    }

    @Test
    void emptyTaskTextIsRejected() {
        assertCode("CORE-CLI-006", () -> received(""));
        assertCode("CORE-CLI-006", () -> received("   \n "));
        assertCode("CORE-CLI-006", () -> received(null));
    }

    @Test
    void taskTextOver20000CharsIsRejected() {
        assertCode("CORE-CLI-006", () -> received("x".repeat(20_001)));
        assertThat(received("x".repeat(20_000)).text()).hasSize(20_000);
    }

    @Test
    void taskTextIsStripped() {
        assertThat(received("  добавь тренч \n").text()).isEqualTo("добавь тренч");
    }

    @Test
    void entryNeedsTaskAndTime() {
        assertThatThrownBy(() -> new JournalEntry.RunStopped(TASK, null, "model_unavailable", "CORE-MDL-001"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new JournalEntry.RunStopped(null, NOW, "model_unavailable", "CORE-MDL-001"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void callBeginArgumentsAreCopied() {
        Map<String, Object> args = new HashMap<>();
        args.put("idempotency_key", "t-42:1");
        JournalEntry.CallBegin begin = new JournalEntry.CallBegin(TASK, NOW, 1, "call_b2", "wardrobe_add_item",
                ToolClass.WRITE_KEYED, args, "t-42:1");
        args.put("extra", 1);

        assertThat(begin.arguments()).containsOnlyKeys("idempotency_key");
    }

    @Test
    void callNoBelowOneIsRejected() {
        assertThatThrownBy(() -> new JournalEntry.CallBegin(TASK, NOW, 0, "call_b2", "wardrobe_add_item",
                ToolClass.WRITE_KEYED, Map.of(), "t-42:0"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void thereAreEighteenEntryTypes() {
        assertThat(JournalEntry.class.getPermittedSubclasses()).hasSize(18);
    }
}
