package org.example.core.domain.window;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.example.core.domain.CoreException;
import org.example.core.domain.ToolCall;

/**
 * Окно модели (раздел 4 design), собирается перед каждым вызовом: правила агента ({@code system}) → задача (первое
 * {@code user}) → ход работы ({@code assistant} с вызовами и {@code tool} на каждый id) → память (последнее
 * {@code user}). Конструктор держит контракт, иначе {@code CORE-WIN-001}.
 */
public record Window(SystemPrompt system, List<Message> messages) {

    public sealed interface Message {

        /** Текст задачи пользователя. */
        record User(String text) implements Message {
        }

        record Assistant(String text, List<ToolCall> calls) implements Message {
            public Assistant {
                text = text == null ? "" : text;
                calls = List.copyOf(calls);
            }
        }

        /** Результат вызова — внешний текст, только здесь (I-9). */
        record Tool(String toolCallId, ToolResultText result) implements Message {
            public String text() {
                return result.text();
            }
        }

        /** Факты памяти — роль {@code user}, только последним сообщением (I-8). */
        record Memory(MemoryText memory) implements Message {
            public String text() {
                return memory.render();
            }
        }
    }

    public Window {
        if (system == null) {
            throw broken("system must be SystemPrompt");
        }
        messages = List.copyOf(messages);
        check(messages);
    }

    /**
     * Резка хода работы (решение 15): пока оценка больше бюджета, уходит самая старая пара целиком, кроме пар с
     * текстом пользователя и пары последнего ответа модели (свежие результаты). Память — в свой бюджет, лишние строки
     * с конца; пустая память сообщения не даёт.
     */
    public static Window assemble(SystemPrompt system, String taskText, List<HistoryItem> history, MemoryText memory,
            WindowBudget budget) {
        List<HistoryItem> kept = new ArrayList<>(history);
        int total = kept.stream().mapToInt(HistoryItem::tokens).sum();
        for (int i = 0; i < kept.size() - 1 && total > budget.historyTokens(); ) {
            HistoryItem item = kept.get(i);
            if (item.userText()) {
                i++;
                continue;
            }
            kept.remove(i);
            total -= item.tokens();
        }
        List<Message> messages = new ArrayList<>();
        messages.add(new Message.User(taskText));
        for (HistoryItem item : kept) {
            messages.add(new Message.Assistant(item.text(), item.calls()));
            for (ToolCall call : item.calls()) {
                ToolResultText result = item.results().get(call.id());
                if (result != null) {
                    messages.add(new Message.Tool(call.id(), result));
                }
            }
        }
        MemoryText fitted = memory.fit(budget.memoryTokens());
        if (!fitted.isEmpty()) {
            messages.add(new Message.Memory(fitted));
        }
        return new Window(system, messages);
    }

    /** У каждого {@code tool_call} — {@code tool} с тем же id сразу после {@code assistant}; память — последней. */
    private static void check(List<Message> messages) {
        for (int i = 0; i < messages.size(); i++) {
            switch (messages.get(i)) {
                case Message.Assistant assistant -> {
                    Set<String> expected = new HashSet<>();
                    assistant.calls().forEach(call -> expected.add(call.id()));
                    int j = i + 1;
                    while (j < messages.size() && messages.get(j) instanceof Message.Tool tool) {
                        if (!expected.remove(tool.toolCallId())) {
                            throw broken("tool " + tool.toolCallId() + " has no call in assistant message");
                        }
                        j++;
                    }
                    if (!expected.isEmpty()) {
                        throw broken("tool_call " + expected.iterator().next() + " has no tool message right after it");
                    }
                    i = j - 1;
                }
                case Message.Tool tool -> throw broken("tool " + tool.toolCallId() + " is not after its assistant");
                case Message.Memory memory -> {
                    if (i != messages.size() - 1) {
                        throw broken("memory must be the last message");
                    }
                }
                case Message.User user -> {
                }
            }
        }
    }

    private static CoreException broken(String rule) {
        return new CoreException("CORE-WIN-001", "window invariant broken: " + rule);
    }
}
