package org.example.core.adapter.observer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import org.example.core.boundary.ext.CoreEvent;
import org.example.core.boundary.ext.CoreObserver;

import tools.jackson.databind.json.JsonMapper;

/** События цикла строками JSON в {@code CORE_EVENTS_LOG}: {@code {"at","event","task_id",…}}. */
public final class EventLogObserver implements CoreObserver {

    private final JsonMapper json = JsonMapper.builder().build();
    private final Path file;
    private final Clock clock;

    public EventLogObserver(Path file, Clock clock) {
        this.file = file;
        this.clock = clock;
    }

    @Override
    public void on(CoreEvent event) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("at", clock.instant().toString());
        switch (event) {
            case CoreEvent.ModelCalled called -> {
                head(line, "model_called", event);
                line.put("step", called.step());
                line.put("usage", Map.of("input", called.usage().input(), "output", called.usage().output(), "total",
                        called.usage().total()));
                line.put("finish_reason", called.finishReason());
            }
            case CoreEvent.ToolCalled called -> {
                head(line, "tool_called", event);
                line.put("call_no", called.callNo());
                line.put("tool", called.tool());
                line.put("status", name(called.status()));
            }
            case CoreEvent.MemoryFailed failed -> {
                head(line, "memory_failed", event);
                line.put("op", failed.op());
                line.put("code", failed.code());
                line.put("reason", failed.reason());
                line.put("elapsed_ms", failed.elapsedMs());
            }
            case CoreEvent.WaitingHuman waiting -> {
                head(line, "waiting_human", event);
                line.put("call_no", waiting.callNo());
            }
            case CoreEvent.TaskStopped stopped -> {
                head(line, "task_stopped", event);
                line.put("reason", stopped.reason());
            }
            case CoreEvent.TaskFinished finished -> {
                head(line, "task_finished", event);
                line.put("reason", name(finished.reason()));
            }
        }
        try {
            Files.writeString(file, json.writeValueAsString(line) + "\n", StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void head(Map<String, Object> line, String name, CoreEvent event) {
        line.put("event", name);
        line.put("task_id", event.taskId().value());
    }

    private static String name(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
