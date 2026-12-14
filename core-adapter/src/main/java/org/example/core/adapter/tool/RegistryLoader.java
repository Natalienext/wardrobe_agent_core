package org.example.core.adapter.tool;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.example.core.domain.CoreException;
import org.example.core.domain.tool.ToolClass;
import org.example.core.domain.tool.ToolRegistry;
import org.example.core.domain.tool.ToolSpec;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Реестр из JSON (раздел 7 design): {@code {"tools":[{name, class, check, confirm, keyParam, visible}]}}. Правила —
 * в {@link ToolSpec} и {@link ToolRegistry}; здесь — форма файла: пропущенное {@code confirm}/{@code visible},
 * незнакомое поле или класс → {@code CORE-REG-001}, умолчаний нет (I-14).
 */
public final class RegistryLoader {

    /** Реестр по умолчанию и реестр строки 6 матрицы ({@code check: none} у отправки). */
    public static final String DEFAULT = "/registry.json";
    public static final String NO_CHECK = "/registry-nocheck.json";

    private static final Set<String> FIELDS = Set.of("name", "class", "check", "confirm", "keyParam", "visible");

    private final JsonMapper json = JsonMapper.builder().build();

    public ToolRegistry load(Path file) {
        try {
            return parse(Files.readAllBytes(file), file.toString());
        } catch (IOException e) {
            throw invalid(file.toString(), "file", "is not readable: " + e);
        }
    }

    public ToolRegistry loadResource(String resource) {
        try (InputStream in = RegistryLoader.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw invalid(resource, "file", "is missing in classpath");
            }
            return parse(in.readAllBytes(), resource);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private ToolRegistry parse(byte[] content, String source) {
        JsonNode root;
        try {
            root = json.readTree(content);
        } catch (JacksonException e) {
            throw invalid(source, "file", "is not JSON: " + e.getOriginalMessage());
        }
        JsonNode tools = root.path("tools");
        if (!tools.isArray()) {
            throw invalid(source, "tools", "must be an array");
        }
        List<ToolSpec> specs = new ArrayList<>();
        for (JsonNode tool : tools) {
            specs.add(spec(tool));
        }
        return new ToolRegistry(specs);
    }

    private static ToolSpec spec(JsonNode tool) {
        String name = text(tool, "name", "<unnamed>");
        for (String field : tool.propertyNames()) {
            if (!FIELDS.contains(field)) {
                throw invalid(name, field, "is unknown");
            }
        }
        return new ToolSpec(text(tool, "name", name), toolClass(name, text(tool, "class", name)),
                Optional.ofNullable(text(tool, "check", name)), flag(tool, "confirm", name),
                text(tool, "keyParam", name), flag(tool, "visible", name));
    }

    /** Поля нет — {@code null}: обязательность решает {@link ToolSpec}. */
    private static String text(JsonNode tool, String field, String name) {
        JsonNode value = tool.get(field);
        if (value == null) {
            return null;
        }
        if (!value.isString()) {
            throw invalid(name, field, "must be a string");
        }
        return value.stringValue();
    }

    private static boolean flag(JsonNode tool, String field, String name) {
        JsonNode value = tool.get(field);
        if (value == null || !value.isBoolean()) {
            throw invalid(name, field, "is required: true or false");
        }
        return value.booleanValue();
    }

    private static ToolClass toolClass(String name, String value) {
        if (value == null) {
            return null;
        }
        try {
            return ToolClass.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw invalid(name, "class", "is unknown: " + value);
        }
    }

    private static CoreException invalid(String tool, String field, String rule) {
        return new CoreException("CORE-REG-001", "registry: " + tool + " " + field + " " + rule);
    }
}
