package org.example.core.adapter.cli;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

import org.example.core.adapter.fault.KillSwitch;
import org.example.core.domain.CoreException;
import org.example.core.domain.exit.Limits;
import org.example.core.domain.window.WindowBudget;

/**
 * Настройки ядра из env (раздел 10 design). Обязательной нет → {@code CORE-CFG-001}, не положительное целое →
 * {@code CORE-CFG-002}. Лимиты задачи и бюджеты окна умолчаний не имеют (Д2).
 */
public record CoreConfig(Path journal, String userId, String memoryUrl, List<String> mcpCommand, String apiUrl,
        Model model, Limits limits, WindowBudget budget, Duration recallTimeout, Duration toolTimeout,
        Optional<Path> registryFile, Optional<Path> eventsLog, boolean autoConfirm, Optional<KillSwitch> kill,
        Optional<Mutation> mutation) {

    /** Намеренно сломанное восстановление — строки 7a и 7b матрицы (раздел 8 design). */
    public enum Mutation { NEW_KEY_ON_RETRY, BLIND_RETRY_IRREVERSIBLE }

    /** {@code CORE_MODEL}: чей ответ получает цикл. */
    public sealed interface Model {

        record Scripted(Path script) implements Model {
        }

        /** Ключ — секрет: в {@code toString} его нет. */
        record OpenRouter(String name, String apiKey) implements Model {
            @Override
            public String toString() {
                return "OpenRouter[name=" + name + "]";
            }
        }
    }

    private static final Pattern WORD = Pattern.compile("\"([^\"]*)\"|\\S+");

    public static CoreConfig from(Map<String, String> env) {
        Path journal = journal(env);
        String userId = required(env, "CORE_USER_ID");
        String memoryUrl = required(env, "CORE_MEMORY_URL");
        List<String> mcpCommand = words(required(env, "CORE_MCP_COMMAND"));
        String apiUrl = required(env, "API_URL");
        Model model = oneOf("CORE_MODEL", required(env, "CORE_MODEL"), List.of("openrouter", "scripted"))
                .equals("openrouter")
                        ? new Model.OpenRouter(required(env, "CORE_MODEL_NAME"), required(env, "OPENROUTER_API_KEY"))
                        : new Model.Scripted(Path.of(required(env, "CORE_MODEL_SCRIPT")));
        Limits limits = new Limits(integer("CORE_MAX_MODEL_CALLS", required(env, "CORE_MAX_MODEL_CALLS")),
                positive("CORE_MAX_TOKENS", required(env, "CORE_MAX_TOKENS"), Long.MAX_VALUE),
                integer("CORE_MAX_ERRORS_IN_ROW", required(env, "CORE_MAX_ERRORS_IN_ROW")),
                integer("CORE_MAX_RESUMES", optional(env, "CORE_MAX_RESUMES").orElse("5")));
        WindowBudget budget = new WindowBudget(
                integer("CORE_HISTORY_BUDGET_TOKENS", required(env, "CORE_HISTORY_BUDGET_TOKENS")),
                integer("CORE_MEMORY_BUDGET_TOKENS", required(env, "CORE_MEMORY_BUDGET_TOKENS")));
        return new CoreConfig(journal, userId, memoryUrl, mcpCommand, apiUrl, model, limits, budget,
                millis(env, "CORE_RECALL_TIMEOUT_MS", "1000"), millis(env, "CORE_TOOL_TIMEOUT_MS", "20000"),
                optional(env, "CORE_REGISTRY_FILE").map(Path::of), optional(env, "CORE_EVENTS_LOG").map(Path::of),
                optional(env, "CORE_AUTO_CONFIRM").filter("1"::equals).isPresent(),
                optional(env, "CORE_KILL_AT").map(at -> new KillSwitch(
                        enumOf(KillSwitch.Point.class, "CORE_KILL_AT", at), required(env, "CORE_KILL_TOOL"),
                        Path.of(required(env, "CORE_KILL_MARKER")))),
                optional(env, "CORE_MUTATION").map(value -> enumOf(Mutation.class, "CORE_MUTATION", value)));
    }

    /** Единственная настройка, которая нужна {@code core answer}. */
    public static Path journal(Map<String, String> env) {
        return Path.of(required(env, "CORE_JOURNAL_PATH"));
    }

    private static String required(Map<String, String> env, String name) {
        return optional(env, name).orElseThrow(() -> new CoreException("CORE-CFG-001", name + " is required"));
    }

    private static Optional<String> optional(Map<String, String> env, String name) {
        return Optional.ofNullable(env.get(name)).map(String::strip).filter(value -> !value.isEmpty());
    }

    private static String oneOf(String name, String value, List<String> allowed) {
        if (!allowed.contains(value)) {
            throw new CoreException("CORE-CFG-001", name + " must be one of: " + String.join(", ", allowed));
        }
        return value;
    }

    private static <E extends Enum<E>> E enumOf(Class<E> type, String name, String value) {
        List<String> allowed = Arrays.stream(type.getEnumConstants()).map(item -> item.name().toLowerCase(Locale.ROOT))
                .toList();
        return Enum.valueOf(type, oneOf(name, value, allowed).toUpperCase(Locale.ROOT));
    }

    private static Duration millis(Map<String, String> env, String name, String byDefault) {
        return Duration.ofMillis(integer(name, optional(env, name).orElse(byDefault)));
    }

    private static int integer(String name, String value) {
        return (int) positive(name, value, Integer.MAX_VALUE);
    }

    private static long positive(String name, String value, long max) {
        try {
            long number = Long.parseLong(value);
            if (number > 0 && number <= max) {
                return number;
            }
        } catch (NumberFormatException e) {
            // та же ошибка, что и для числа вне диапазона
        }
        throw new CoreException("CORE-CFG-002", name + " must be a positive integer");
    }

    /** Команда по словам; путь с пробелами — в двойных кавычках. */
    private static List<String> words(String command) {
        return WORD.matcher(command).results().map(CoreConfig::word).toList();
    }

    private static String word(MatchResult match) {
        return match.group(1) == null ? match.group() : match.group(1);
    }
}
