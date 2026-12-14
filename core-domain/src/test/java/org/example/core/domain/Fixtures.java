package org.example.core.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.CallStatus;
import org.example.core.domain.journal.JournalEntry.DecidedBy;
import org.example.core.domain.journal.JournalEntry.SkipReason;
import org.example.core.domain.tool.ToolClass;

/** Общее для тестов domain: время, проверка кода ошибки, записи журнала задачи {@link #TASK}. */
public final class Fixtures {

    public static final Instant NOW = Instant.parse("2026-12-13T10:00:00Z");
    public static final TaskId TASK = new TaskId("t-42");

    private Fixtures() {
    }

    public static void assertCode(String code, Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(CoreException.class, e -> assertThat(e.code()).isEqualTo(code));
    }

    public static JournalEntry.TaskReceived received() {
        return new JournalEntry.TaskReceived(TASK, NOW, "добавь бежевый тренч", "cli:run", "u1", "core-t-42");
    }

    /** Ход памяти задачи открыт: дальше {@code nextAction} решает по остальным записям. */
    public static JournalEntry.TurnOpened opened() {
        return new JournalEntry.TurnOpened(TASK, NOW, JournalEntry.TurnKind.MAIN, "j:t-42", "t-001", false, false);
    }

    public static ToolCall call(String id, String name) {
        return new ToolCall(id, name, "{}", Map.of());
    }

    public static ModelReply reply(String text, int tokens, ToolCall... calls) {
        return new ModelReply(text, Arrays.asList(calls), new Usage(tokens, 0, tokens),
                calls.length == 0 ? "stop" : "tool_calls", "m");
    }

    public static JournalEntry.ModelResponse response(int step, ModelReply reply) {
        return new JournalEntry.ModelResponse(TASK, NOW, step, reply);
    }

    public static JournalEntry.ModelResponse response(int step, ToolCall... calls) {
        return response(step, reply("", 10, calls));
    }

    public static JournalEntry.CallBegin begin(int callNo, String toolCallId) {
        return new JournalEntry.CallBegin(TASK, NOW, callNo, toolCallId, "wardrobe_search", ToolClass.READ, Map.of(),
                null);
    }

    public static JournalEntry.CallEnd end(int callNo, CallStatus status) {
        return new JournalEntry.CallEnd(TASK, NOW, callNo, status, "{}", null, DecidedBy.TOOL, false);
    }

    public static JournalEntry.CallSkipped skipped(String toolCallId, SkipReason reason) {
        return new JournalEntry.CallSkipped(TASK, NOW, toolCallId, "x", reason, "");
    }

    public static JournalEntry.QuestionAsked asked(String toolCallId) {
        return new JournalEntry.QuestionAsked(TASK, NOW, toolCallId, "Какого цвета?", List.of("бежевый"));
    }

    public static JournalEntry.UserReply userReply(String toolCallId) {
        return new JournalEntry.UserReply(TASK, NOW, toolCallId, "1", "бежевый");
    }

    public static TaskState state(JournalEntry... entries) {
        return TaskState.from(Arrays.asList(entries));
    }
}
