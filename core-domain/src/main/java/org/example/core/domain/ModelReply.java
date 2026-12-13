package org.example.core.domain;

import java.util.List;
import java.util.Set;

/** Ответ модели целиком, как он хранится в журнале. Без {@code usage} — {@code CORE-MDL-002}. */
public record ModelReply(String text, List<ToolCall> calls, Usage usage, String finishReason, String model) {

    public ModelReply {
        if (usage == null) {
            throw new CoreException("CORE-MDL-002", "model reply without usage");
        }
        text = text == null ? "" : text;
        calls = calls == null ? List.of() : List.copyOf(calls);
    }

    private static final Set<String> CUT = Set.of("length", "content_filter", "error");

    /** Ответ обрезан или прерван провайдером: {@code finish_reason} = {@code length/content_filter/error}. */
    public boolean cut() {
        return finishReason != null && CUT.contains(finishReason);
    }

    /** Ответ, который не продвигает задачу: вызовов нет, а текст пуст или обрезан. Ошибка подряд +1. */
    public boolean empty() {
        return calls.isEmpty() && (text.isBlank() || cut());
    }
}
