package org.example.core.domain.window;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.example.core.domain.ToolCall;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.CallBegin;
import org.example.core.domain.journal.JournalEntry.CallEnd;
import org.example.core.domain.journal.JournalEntry.CallSkipped;
import org.example.core.domain.journal.JournalEntry.ModelResponse;
import org.example.core.domain.journal.JournalEntry.SkipReason;
import org.example.core.domain.journal.JournalEntry.UserReply;

/**
 * Единица хода работы: ответ модели ({@code assistant} с вызовами) и результаты его вызовов по {@code tool_call_id}.
 * Режется только целиком. {@code userText} — среди результатов есть текст пользователя ({@code ask_user},
 * {@code call_skipped(edited)}): такая пара не режется (решение 15).
 */
public record HistoryItem(String text, List<ToolCall> calls, Map<String, ToolResultText> results,
        boolean userText) {

    public HistoryItem {
        text = text == null ? "" : text;
        calls = List.copyOf(calls);
        results = Collections.unmodifiableMap(new LinkedHashMap<>(results));
    }

    /** Оценка токенов пары: текст ответа, имена и аргументы вызовов, результаты. */
    public int tokens() {
        StringBuilder all = new StringBuilder(text);
        calls.forEach(call -> all.append(call.name()).append(call.argumentsRaw()));
        results.values().forEach(result -> all.append(result.text()));
        return TokenEstimate.of(all.toString());
    }

    /** Ход работы из записей задачи: по паре на {@code model_response}, результаты — после него до следующего. */
    public static List<HistoryItem> of(List<JournalEntry> entries) {
        List<HistoryItem> items = new ArrayList<>();
        ModelResponse current = null;
        Map<String, ToolResultText> results = new LinkedHashMap<>();
        Map<Integer, String> begun = new HashMap<>();
        boolean userText = false;
        for (JournalEntry entry : entries) {
            switch (entry) {
                case ModelResponse response -> {
                    if (current != null) {
                        items.add(item(current, results, userText));
                    }
                    current = response;
                    results = new LinkedHashMap<>();
                    userText = false;
                }
                case CallBegin begin -> begun.put(begin.callNo(), begin.toolCallId());
                case CallEnd end -> results.put(begun.get(end.callNo()), new ToolResultText(end.result()));
                case CallSkipped skipped -> {
                    results.put(skipped.toolCallId(), new ToolResultText(skipped.text()));
                    userText |= skipped.reason() == SkipReason.EDITED;
                }
                case UserReply reply -> {
                    results.put(reply.toolCallId(),
                            new ToolResultText(reply.option() != null ? reply.option() : reply.text()));
                    userText = true;
                }
                default -> {
                }
            }
        }
        if (current != null) {
            items.add(item(current, results, userText));
        }
        return items;
    }

    private static HistoryItem item(ModelResponse response, Map<String, ToolResultText> results, boolean userText) {
        return new HistoryItem(response.reply().text(), response.reply().calls(), results, userText);
    }
}
