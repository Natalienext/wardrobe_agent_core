package org.example.core.adapter.support;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.example.core.adapter.journal.SqliteJournal;
import org.example.core.domain.TaskId;
import org.example.core.domain.journal.JournalEntry;

/**
 * Ядро отдельным процессом: {@code target/core.jar}, настройки — только из {@link #env}. stdin — не терминал.
 */
public final class CoreProcess {

    public record Result(int exitCode, String stdout, String stderr) {
    }

    private static final long TIMEOUT_SECONDS = 90;

    public final Map<String, String> env = new HashMap<>();
    private final Path dir;

    /** {@code dir} — папка теста для журнала, сценария и вывода; лимиты — значения тестов, не рекомендация. */
    public CoreProcess(Path dir, L6Process l6, FakeMemoryServer memory, String script) throws IOException {
        this.dir = dir;
        List<String> mcp = L6Process.mcpCommand().stream().map(word -> '"' + word + '"').toList();
        env.putAll(Map.of("CORE_JOURNAL_PATH", dir.resolve("journal.db").toString(), "CORE_USER_ID", "u1",
                "CORE_MEMORY_URL", memory.url(), "CORE_MCP_COMMAND", String.join(" ", mcp), "API_URL", l6.url(),
                "CORE_MODEL", "scripted", "CORE_MODEL_SCRIPT",
                Files.writeString(dir.resolve("script.json"), script).toString()));
        env.putAll(Map.of("CORE_MAX_MODEL_CALLS", "10", "CORE_MAX_TOKENS", "10000", "CORE_MAX_ERRORS_IN_ROW", "3",
                "CORE_HISTORY_BUDGET_TOKENS", "10000", "CORE_MEMORY_BUDGET_TOKENS", "500"));
    }

    public Result run(String stdin, String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of(L6Process.java(), "-jar", jar().toString()));
        command.addAll(List.of(args));
        Path in = Files.writeString(dir.resolve("stdin.txt"), stdin);
        Path out = dir.resolve("stdout.txt");
        Path err = dir.resolve("stderr.txt");
        ProcessBuilder builder = new ProcessBuilder(command).directory(dir.toFile()).redirectInput(in.toFile())
                .redirectOutput(out.toFile()).redirectError(err.toFile());
        builder.environment().keySet().removeIf(name -> name.startsWith("CORE_") || name.equals("API_URL"));
        builder.environment().putAll(env);
        Process process = builder.start();
        if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
            throw new AssertionError("ядро не закончило за " + TIMEOUT_SECONDS + " с: " + Files.readString(out)
                    + Files.readString(err));
        }
        return new Result(process.exitValue(), Files.readString(out, StandardCharsets.UTF_8),
                Files.readString(err, StandardCharsets.UTF_8));
    }

    /** Журнал задачи после выхода процесса. */
    public List<JournalEntry> journal(String taskId) {
        try (SqliteJournal journal = SqliteJournal.open(Path.of(env.get("CORE_JOURNAL_PATH")))) {
            return journal.readTask(new TaskId(taskId));
        }
    }

    public <T extends JournalEntry> List<T> journal(String taskId, Class<T> type) {
        return journal(taskId).stream().filter(type::isInstance).map(type::cast).toList();
    }

    private static Path jar() {
        Path jar = L6Process.root().resolve("core-adapter/target/core.jar");
        if (!Files.isRegularFile(jar)) {
            throw new AssertionError("нет " + jar + ": соберите ядро: `mvn package`");
        }
        return jar;
    }
}
