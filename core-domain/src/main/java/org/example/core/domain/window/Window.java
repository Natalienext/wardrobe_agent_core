package org.example.core.domain.window;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.example.core.domain.TaskState;
import org.example.core.domain.ToolCall;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.CallBegin;
import org.example.core.domain.journal.JournalEntry.CallEnd;
import org.example.core.domain.journal.JournalEntry.CallSkipped;
import org.example.core.domain.journal.JournalEntry.ModelResponse;
import org.example.core.domain.journal.JournalEntry.TaskReceived;
import org.example.core.domain.journal.JournalEntry.UserReply;

/**
 * Окно модели, собранное из журнала перед каждым вызовом: правила агента ({@code system}) → задача (первое
 * {@code user}) → ход работы ({@code assistant} с вызовами и {@code tool} на каждый id). Бюджеты и память — М5.
 */
public record Window(SystemPrompt system, List<Message> messages) {

    public sealed interface Message {

        record User(String text) implements Message {
        }

        record Assistant(String text, List<ToolCall> calls) implements Message {
        }

        record Tool(String toolCallId, String text) implements Message {
        }
    }

    public Window {
        if (system == null) {
            throw new IllegalArgumentException("window needs system prompt");
        }
        messages = List.copyOf(messages);
    }

    public static Window assemble(SystemPrompt system, TaskState state) {
        List<Message> messages = new ArrayList<>();
        Map<String, String> results = results(state.entries());
        for (JournalEntry entry : state.entries()) {
            switch (entry) {
                case TaskReceived received -> messages.add(new Message.User(received.text()));
                case ModelResponse response -> {
                    messages.add(new Message.Assistant(response.reply().text(), response.reply().calls()));
                    for (ToolCall call : response.reply().calls()) {
                        String key = response.step() + "/" + call.id();
                        if (results.containsKey(key)) {
                            messages.add(new Message.Tool(call.id(), results.get(key)));
                        }
                    }
                }
                default -> {
                }
            }
        }
        return new Window(system, messages);
    }

    /** Результат каждого вызова по ключу {@code "<step>/<tool_call_id>"}: {@code call_end}, {@code call_skipped}, {@code user_reply}. */
    private static Map<String, String> results(List<JournalEntry> entries) {
        Map<String, String> results = new HashMap<>();
        Map<Integer, String> beginKeys = new HashMap<>();
        int step = 0;
        for (JournalEntry entry : entries) {
            switch (entry) {
                case ModelResponse response -> step = response.step();
                case CallBegin begin -> beginKeys.put(begin.callNo(), step + "/" + begin.toolCallId());
                case CallEnd end -> results.put(beginKeys.get(end.callNo()), end.result());
                case CallSkipped skipped -> results.put(step + "/" + skipped.toolCallId(), skipped.text());
                case UserReply reply -> results.put(step + "/" + reply.toolCallId(),
                        reply.option() != null ? reply.option() : reply.text());
                default -> {
                }
            }
        }
        return results;
    }
}
