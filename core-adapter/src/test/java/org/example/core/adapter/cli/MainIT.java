package org.example.core.adapter.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.example.core.adapter.support.CoreProcess;
import org.example.core.adapter.support.FakeMemoryServer;
import org.example.core.adapter.support.L6Process;
import org.example.core.adapter.support.Script;
import org.example.core.domain.exit.ExitReason;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.tool.ToolClass;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Ядро процессом ({@code core.jar}): модель по сценарию, настоящий Л6 с заглушкой отправки, Л8 — локальный сервер. */
class MainIT {

    @TempDir
    static Path l6Dir;
    private static L6Process l6;

    @TempDir
    Path dir;
    private FakeMemoryServer memory;

    @BeforeAll
    static void startL6() throws Exception {
        l6 = L6Process.startApi(l6Dir, Map.of());
    }

    @AfterAll
    static void stopL6() {
        if (l6 != null) {
            l6.close();
        }
    }

    @BeforeEach
    void startMemory() throws Exception {
        memory = new FakeMemoryServer();
    }

    @AfterEach
    void stopMemory() {
        memory.close();
    }

    private CoreProcess core(String... replies) throws Exception {
        return new CoreProcess(dir, l6, memory, Script.of(replies));
    }

    private static void assertExit(CoreProcess.Result result, int code) {
        assertThat(result.exitCode()).as("%s", result).isEqualTo(code);
    }

    @Test
    void taskWithThreeToolClassesReachesRunDone() throws Exception {
        long created = l6.stat("items_created");
        long sent = l6.stat("messages_sent");
        long reads = l6.stat("reads");
        CoreProcess core = core(Script.SEARCH, Script.ADD_ITEM, Script.SEND, Script.DONE);
        Path events = dir.resolve("events.jsonl");
        core.env.put("CORE_EVENTS_LOG", events.toString());

        CoreProcess.Result result = core.run("1\n1\n", "run", "--task-id", "t-1", "добавь бежевый тренч");

        assertExit(result, 0);
        assertThat(result.stderr()).isEmpty();
        assertThat(result.stdout()).contains("Выполнить wardrobe_add_item", "Тренч бежевый").endsWith("Готово\n");
        assertThat(core.journal("t-1", JournalEntry.RunDone.class)).extracting(JournalEntry.RunDone::reason)
                .containsExactly(ExitReason.DONE);
        assertThat(core.journal("t-1", JournalEntry.TaskReceived.class).getFirst().text())
                .isEqualTo("добавь бежевый тренч");
        assertThat(core.journal("t-1", JournalEntry.CallBegin.class)).extracting(JournalEntry.CallBegin::toolClass)
                .containsExactly(ToolClass.READ, ToolClass.WRITE_KEYED, ToolClass.IRREVERSIBLE);
        assertThat(core.journal("t-1", JournalEntry.CallEnd.class)).extracting(JournalEntry.CallEnd::status)
                .containsOnly(JournalEntry.CallStatus.OK);
        assertThat(l6.stat("reads") - reads).isEqualTo(1);
        assertThat(l6.stat("items_created") - created).isEqualTo(1);
        assertThat(l6.stat("messages_sent") - sent).isEqualTo(1);
        assertThat(memory.bodies("/turns")).singleElement()
                .satisfies(turn -> assertThat(turn.path("user_text").stringValue()).isEqualTo("добавь бежевый тренч"));
        assertThat(memory.bodies("/turns/close")).singleElement().satisfies(
                turn -> assertThat(turn.path("assistant_text").stringValue()).isEqualTo("Готово"));
        assertThat(memory.bodies("/recall")).hasSize(4);
        assertThat(Files.readAllLines(events)).hasSize(8).last().asString().contains("task_finished");

        CoreProcess.Result again = core.run("", "run", "--task-id", "t-1", "добавь ещё");

        assertExit(again, 6);
        assertThat(again.stderr()).isEqualTo("CORE-CLI-001: task t-1 already exists (done: done)\n");
    }

    @Test
    void refusedConfirmationHasNoEffect() throws Exception {
        long created = l6.stat("items_created");
        CoreProcess core = core(Script.ADD_ITEM, Script.DONE);

        assertExit(core.run("2\n", "run", "--task-id", "t-1", "добавь тренч"), 0);

        assertThat(l6.stat("items_created")).isEqualTo(created);
        assertThat(core.journal("t-1", JournalEntry.CallBegin.class)).isEmpty();
    }

    @Test
    void questionWithoutInputIsAskedAgainByNextStart() throws Exception {
        CoreProcess core = core(Script.call("c1", "ask_user", "{\"question\":\"Какого цвета?\",\"options\":[\"бежевый\"]}"),
                Script.DONE);

        CoreProcess.Result closed = core.run("", "run", "--task-id", "t-1", "добавь тренч");

        assertExit(closed, 6);
        assertThat(closed.stderr()).isEqualTo("CORE-CLI-008: input closed, question is not answered\n");
        assertExit(core.run("1\n", "resume"), 0);
        assertThat(core.journal("t-1", JournalEntry.UserReply.class)).extracting(JournalEntry.UserReply::option)
                .containsExactly("бежевый");
        assertThat(core.journal("t-1", JournalEntry.RunResumed.class)).isEmpty();
    }

    @Test
    void unavailableModelExitsWithFiveAndTaskStays() throws Exception {
        CoreProcess core = core(Script.SEARCH);

        CoreProcess.Result result = core.run("", "run", "--task-id", "t-1", "что надеть");

        assertExit(result, 5);
        assertThat(core.journal("t-1")).last().isInstanceOf(JournalEntry.RunStopped.class);
    }

    @Test
    void startErrorsAreCodeAndMessage() throws Exception {
        CoreProcess core = core(Script.DONE);
        assertExit(core.run("", "run", "добавь"), 6);
        assertThat(core.run("", "answer", "t-9", "sent"))
                .isEqualTo(new CoreProcess.Result(6, "", "CORE-CLI-002: task t-9 not found\n"));

        core.env.remove("CORE_MAX_TOKENS");

        assertThat(core.run("", "resume"))
                .isEqualTo(new CoreProcess.Result(6, "", "CORE-CFG-001: CORE_MAX_TOKENS is required\n"));
    }
}
