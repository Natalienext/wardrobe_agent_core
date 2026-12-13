package org.example.core.domain.tool;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Схема инструмента для модели: имя, описание, JSON Schema параметров. */
public record ToolSchema(String name, String description, Map<String, Object> parameters) {

    public ToolSchema {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("tool schema needs a name");
        }
        description = description == null ? "" : description;
        parameters = parameters == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(parameters));
    }
}
