package org.example.core.domain.tool;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Аргументы вызова против схемы инструмента ({@code inputSchema} из {@code tools/list}) до {@code call_begin}
 * (решения 34, 35): обязательные поля, типы и {@code enum}, в том числе у элементов массива. Остальные значения
 * (длины, списки вне схемы) проверяет API (решение 32). {@code null} — то же, что поля нет: так его принимает и
 * MCP-сервер.
 */
public final class ArgumentsCheck {

    private ArgumentsCheck() {
    }

    /** Первое несоответствие схеме; пусто — вызов можно исполнять. */
    public static Optional<String> mismatch(ToolSchema schema, Map<String, Object> arguments) {
        if (schema.parameters().get("required") instanceof List<?> required) {
            for (Object name : required) {
                if (arguments.get(String.valueOf(name)) == null) {
                    return Optional.of(name + " is required");
                }
            }
        }
        if (schema.parameters().get("properties") instanceof Map<?, ?> properties) {
            for (Map.Entry<String, Object> argument : arguments.entrySet()) {
                if (argument.getValue() != null && properties.get(argument.getKey()) instanceof Map<?, ?> property) {
                    Optional<String> wrong = wrongValue(argument.getKey(), property, argument.getValue());
                    if (wrong.isPresent()) {
                        return wrong;
                    }
                }
            }
        }
        return Optional.empty();
    }

    private static Optional<String> wrongValue(String path, Map<?, ?> schema, Object value) {
        List<?> types = switch (schema.get("type")) {
            case String type -> List.of(type);
            case List<?> union -> union;
            case null, default -> List.of();
        };
        if (!types.isEmpty() && types.stream().noneMatch(type -> matches(String.valueOf(type), value))) {
            return Optional.of(path + " must be " + String.join(" or ", types.stream().map(String::valueOf).toList()));
        }
        if (schema.get("enum") instanceof List<?> allowed
                && allowed.stream().noneMatch(item -> Objects.equals(item, value))) {
            return Optional.of(path + " must be one of: "
                    + String.join(", ", allowed.stream().map(String::valueOf).toList()));
        }
        if (value instanceof List<?> items && schema.get("items") instanceof Map<?, ?> itemSchema) {
            for (int i = 0; i < items.size(); i++) {
                Optional<String> wrong = wrongValue(path + "[" + i + "]", itemSchema, items.get(i));
                if (wrong.isPresent()) {
                    return wrong;
                }
            }
        }
        return Optional.empty();
    }

    private static boolean matches(String type, Object value) {
        return switch (type) {
            case "string" -> value instanceof String;
            case "array" -> value instanceof List<?>;
            case "object" -> value instanceof Map<?, ?>;
            case "boolean" -> value instanceof Boolean;
            case "number" -> value instanceof Number;
            case "integer" -> value instanceof Number number && whole(number);
            case "null" -> value == null;
            default -> true;
        };
    }

    /** По JSON Schema {@code 5.0} — целое. */
    private static boolean whole(Number number) {
        return switch (number) {
            case Double d -> !d.isInfinite() && d == Math.rint(d);
            case Float f -> !f.isInfinite() && f == Math.rint(f);
            case BigDecimal big -> big.stripTrailingZeros().scale() <= 0;
            case BigInteger big -> true;
            default -> true;
        };
    }
}
