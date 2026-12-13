package org.example.core.domain.tool;

import java.util.Optional;

import org.example.core.domain.CoreException;

/**
 * Запись реестра. Правила конструктора ({@code CORE-REG-001}, ядро не стартует): класс обязателен; {@code IRREVERSIBLE}
 * требует поле {@code check}, у других классов оно запрещено; {@code WRITE_KEYED} и {@code IRREVERSIBLE} требуют
 * {@code keyParam} и {@code confirm=true}. Умолчаний нет (I-14).
 */
public record ToolSpec(String name, ToolClass cls, Optional<String> check, boolean confirm, String keyParam,
        boolean visible) {

    public static final String NO_CHECK = "none";

    public ToolSpec {
        if (name == null || name.isBlank()) {
            throw new CoreException("CORE-REG-001", "registry: <unnamed> name is required");
        }
        check = check == null ? Optional.empty() : check;
        if (cls == null) {
            throw invalid(name, "class", "is required");
        }
        if (cls == ToolClass.IRREVERSIBLE && check.filter(value -> !value.isBlank()).isEmpty()) {
            throw invalid(name, "check", "is required for IRREVERSIBLE (tool of class CHECK or \"none\")");
        }
        if (cls != ToolClass.IRREVERSIBLE && check.isPresent()) {
            throw invalid(name, "check", "is allowed only for IRREVERSIBLE");
        }
        if (cls == ToolClass.WRITE_KEYED || cls == ToolClass.IRREVERSIBLE) {
            if (keyParam == null || keyParam.isBlank()) {
                throw invalid(name, "keyParam", "is required for " + cls);
            }
            if (!confirm) {
                throw invalid(name, "confirm", "must be true for " + cls);
            }
        }
    }

    static CoreException invalid(String tool, String field, String rule) {
        return new CoreException("CORE-REG-001", "registry: " + tool + " " + field + " " + rule);
    }
}
