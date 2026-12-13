package org.example.core.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Вызов инструмента из ответа модели. {@code argumentsRaw} — строка модели дословно; {@code arguments} —
 * разобранный JSON-объект или {@code null}, если строка не JSON-объект.
 */
public record ToolCall(String id, String name, String argumentsRaw, Map<String, Object> arguments) {

    public ToolCall {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("tool call id is required");
        }
        if (name == null) {
            throw new IllegalArgumentException("tool call " + id + " has no name");
        }
        if (argumentsRaw == null) {
            throw new IllegalArgumentException("tool call " + id + " has no arguments string");
        }
        arguments = arguments == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(arguments));
    }
}
