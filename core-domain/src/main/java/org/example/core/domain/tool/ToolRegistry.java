package org.example.core.domain.tool;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.example.core.domain.CoreException;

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

    /** Сверка с {@code tools/list}: у каждой записи из файла есть инструмент сервера, иначе {@code CORE-REG-002}. */
    public void requireListed(List<ToolSchema> listed) {
        Set<String> names = listed.stream().map(ToolSchema::name).collect(Collectors.toSet());
        for (ToolSpec spec : specs.values()) {
            if (spec.cls() != ToolClass.DIALOG && !names.contains(spec.name())) {
                throw new CoreException("CORE-REG-002",
                        "registry: " + spec.name() + " not provided by MCP server");
            }
        }
    }

    /**
     * Схемы для модели (раздел 4): инструменты сервера, у которых есть видимая запись реестра, без параметра
     * {@code keyParam} (ключ подставляет ядро), плюс {@code ask_user}. Скрытые и незарегистрированные — не видны.
     */
    public List<ToolSchema> forModel(List<ToolSchema> listed) {
        List<ToolSchema> schemas = new ArrayList<>();
        for (ToolSchema schema : listed) {
            ToolSpec spec = specs.get(schema.name());
            if (spec == null || !spec.visible() || spec.cls() == ToolClass.DIALOG) {
                continue;
            }
            schemas.add(spec.keyParam() == null ? schema : withoutParam(schema, spec.keyParam()));
        }
        schemas.add(askUserSchema());
        return List.copyOf(schemas);
    }

    private static ToolSchema withoutParam(ToolSchema schema, String param) {
        Map<String, Object> parameters = new LinkedHashMap<>(schema.parameters());
        if (parameters.get("properties") instanceof Map<?, ?> properties) {
            Map<Object, Object> rest = new LinkedHashMap<>(properties);
            rest.remove(param);
            parameters.put("properties", rest);
        }
        if (parameters.get("required") instanceof List<?> required) {
            parameters.put("required", required.stream().filter(name -> !param.equals(name)).toList());
        }
        return new ToolSchema(schema.name(), schema.description(), parameters);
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
