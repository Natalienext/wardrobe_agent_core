package org.example.core.adapter.observer;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.example.core.boundary.ext.CoreEvent;
import org.example.core.domain.TaskId;
import org.example.core.domain.Usage;
import org.example.core.domain.exit.ExitReason;
import org.example.core.domain.journal.JournalEntry.CallStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class EventLogObserverTest {

    private static final TaskId TASK = new TaskId("t-42");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-14T10:00:00Z"), ZoneOffset.UTC);

    @TempDir
    Path dir;

    @Test
    void everyEventIsOneJsonLineAndRestartAppends() throws Exception {
        Path file = dir.resolve("events.jsonl");
        List<CoreEvent> events = List.of(new CoreEvent.ModelCalled(TASK, 1, new Usage(10, 5, 15), "stop"),
                new CoreEvent.ToolCalled(TASK, 1, "outfit_send", CallStatus.OK),
                new CoreEvent.MemoryFailed(TASK, "recall", "CORE-MEM-001", "строка\nи \"кавычки\"", 1000),
                new CoreEvent.WaitingHuman(TASK, 2), new CoreEvent.TaskStopped(TASK, "model_unavailable"),
                new CoreEvent.TaskFinished(TASK, ExitReason.MAX_TURNS));

        events.subList(0, 3).forEach(new EventLogObserver(file, CLOCK)::on);
        events.subList(3, 6).forEach(new EventLogObserver(file, CLOCK)::on);

        List<JsonNode> lines = Files.readAllLines(file).stream().map(JsonMapper.builder().build()::readTree).toList();
        assertThat(lines).extracting(line -> line.path("event").stringValue()).containsExactly("model_called",
                "tool_called", "memory_failed", "waiting_human", "task_stopped", "task_finished");
        assertThat(lines).allSatisfy(line -> {
            assertThat(line.path("task_id").stringValue()).isEqualTo("t-42");
            assertThat(line.path("at").stringValue()).isEqualTo("2026-12-14T10:00:00Z");
        });
        assertThat(lines.get(0).path("usage").path("total").intValue()).isEqualTo(15);
        assertThat(lines.get(1).path("status").stringValue()).isEqualTo("ok");
        assertThat(lines.get(2).path("reason").stringValue()).isEqualTo("строка\nи \"кавычки\"");
        assertThat(lines.get(5).path("reason").stringValue()).isEqualTo("max_turns");
    }
}
