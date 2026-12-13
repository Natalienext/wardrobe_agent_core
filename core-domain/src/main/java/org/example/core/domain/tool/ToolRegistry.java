package org.example.core.domain.tool;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Реестр инструментов: записи из файла плюс {@code ask_user} ({@code DIALOG}), который добавляется в коде. Проверка
 * {@code IRREVERSIBLE} должна называть инструмент класса {@code CHECK} или {@code "none"} ({@code CORE-REG-001}).
 */
public final class ToolRegistry {

    public static final String ASK_USER = "ask_user";

    private static final ToolSpec ASK_USER_SPEC = new ToolSpec(ASK_USER, ToolClass.DIALOG, Optional.empty(), false,
            null, true);

    private final Map<String, ToolSpec> specs = new LinkedHashMap<>();

    public ToolRegistry(List<ToolSpec> fromFile) {
        for (ToolSpec spec : fromFile) {
            if (spec.cls() == ToolClass.DIALOG) {
                throw ToolSpec.invalid(spec.name(), "class", "DIALOG is built in, not from registry file");
            }
            if (specs.putIfAbsent(spec.name(), spec) != null || ASK_USER.equals(spec.name())) {
                throw ToolSpec.invalid(spec.name(), "name", "is duplicated");
            }
        }
        for (ToolSpec spec : fromFile) {
            spec.check().filter(check -> !ToolSpec.NO_CHECK.equals(check)).ifPresent(check -> {
                ToolSpec target = specs.get(check);
                if (target == null || target.cls() != ToolClass.CHECK) {
                    throw ToolSpec.invalid(spec.name(), "check", "must name a tool of class CHECK or \"none\"");
                }
            });
        }
        specs.put(ASK_USER, ASK_USER_SPEC);
    }

    /** Запись для вызова от модели: пусто для имени вне реестра и для {@code visible=false} (П-3, AC-10). */
    public Optional<ToolSpec> lookupForModel(String name) {
        return Optional.ofNullable(specs.get(name)).filter(ToolSpec::visible);
    }

    /** Схема {@code ask_user}: {@code question} 1..1000, {@code options} — до 5 строк. */
    public static ToolSchema askUserSchema() {
        return new ToolSchema(ASK_USER, "Задать вопрос пользователю и дождаться ответа", Map.of(
                "type", "object",
                "properties", Map.of(
                        "question", Map.of("type", "string", "minLength", 1, "maxLength", 1000),
                        "options", Map.of("type", "array", "items", Map.of("type", "string"), "maxItems", 5)),
                "required", List.of("question")));
    }
}
