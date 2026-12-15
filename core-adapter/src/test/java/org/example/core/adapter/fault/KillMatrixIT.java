package org.example.core.adapter.fault;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.example.core.adapter.support.CoreProcess;
import org.example.core.adapter.support.FakeMemoryServer;
import org.example.core.adapter.support.L6Process;
import org.example.core.adapter.support.Script;
import org.example.core.adapter.tool.RegistryLoader;
import org.example.core.domain.exit.ExitReason;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.CallEnd;
import org.example.core.domain.journal.JournalEntry.CallStatus;
import org.example.core.domain.journal.JournalEntry.DecidedBy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Матрица падений (раздел 8 design): ядро процессом падает через {@code halt(137)}, рестарт — {@code core resume}.
 * Эффекты считает настоящий {@code wardrobe-api} ({@code /api/stats}) с {@code StubMessageSender}, каждая строка — с
 * чистой базы. Строки 7a и 7b — сломанное ядро: два эффекта доказывают, что матрица такое ловит.
 */
class KillMatrixIT {

    private static final String TASK = "t-1";

    @TempDir
    Path dir;
    private L6Process l6;
    private FakeMemoryServer memory;

    @BeforeEach
    void start() throws Exception {
        l6 = L6Process.startApi(dir, Map.of());
        memory = new FakeMemoryServer();
    }

    @AfterEach
    void stop() {
        if (memory != null) {
            memory.close();
        }
        if (l6 != null) {
            l6.close();
        }
    }

    /** Первый запуск: падает в точке {@code killAt} инструмента {@code tool}. */
    private CoreProcess crashed(String reply, String tool, String killAt, Map<String, String> env) throws Exception {
        CoreProcess core = new CoreProcess(dir, l6, memory, Script.of(reply, Script.DONE));
        core.env.putAll(Map.of("CORE_AUTO_CONFIRM", "1", "CORE_KILL_AT", killAt, "CORE_KILL_TOOL", tool,
                "CORE_KILL_MARKER", dir.resolve("killed").toString()));
        core.env.putAll(env);

        assertExit(core.run("", "run", "--task-id", TASK, "образ на завтра"), 137);

        assertThat(dir.resolve("killed")).exists();
        assertThat(core.journal(TASK, JournalEntry.CallBegin.class)).hasSize(1);
        assertThat(core.journal(TASK, CallEnd.class)).hasSize(killAt.equals("after_end") ? 1 : 0);
        return core;
    }

    private static void assertExit(CoreProcess.Result result, int code) {
        assertThat(result.exitCode()).as("%s", result).isEqualTo(code);
    }

    /** Задача доведена до {@code run_done(done)} за {@code resumes} подъёмов; вызов один и закрыт один раз. */
    private static CallEnd finished(CoreProcess core, int resumes) {
        assertThat(core.journal(TASK, JournalEntry.RunDone.class)).extracting(JournalEntry.RunDone::reason)
                .containsExactly(ExitReason.DONE);
        assertThat(core.journal(TASK, JournalEntry.RunResumed.class)).hasSize(resumes);
        assertThat(core.journal(TASK, JournalEntry.ModelResponse.class)).hasSize(2);
        assertThat(core.journal(TASK, JournalEntry.CallBegin.class)).hasSize(1);
        assertThat(core.journal(TASK, CallEnd.class)).hasSize(1);
        CallEnd end = core.journal(TASK, CallEnd.class).getFirst();
        assertThat(end.status()).isEqualTo(CallStatus.OK);
        return end;
    }

    private void assertEffects(String row, String counter, long expected) throws Exception {
        System.out.printf("KillMatrix %s: ожидание %s=%d, /api/stats %s%n", row, counter, expected, l6.stats());
        assertThat(l6.stat(counter)).as("строка %s, %s", row, counter).isEqualTo(expected);
    }

    @Test
    void row1ReadIsNotRepeatedAfterEnd() throws Exception {
        CoreProcess core = crashed(Script.GET_ITEM, "wardrobe_get_item", "after_end", Map.of());

        assertExit(core.run("", "resume"), 0);

        assertEffects("1", "reads", 1);
        assertThat(finished(core, 1).retried()).isFalse();
    }

    @Test
    void row2WriteIsRepeatedWithSameKeyAfterBegin() throws Exception {
        CoreProcess core = crashed(Script.ADD_ITEM, "wardrobe_add_item", "after_begin", Map.of());
        assertThat(l6.stat("items_created")).isZero();

        assertExit(core.run("", "resume"), 0);

        assertEffects("2", "items_created", 1);
        CallEnd end = finished(core, 1);
        assertThat(end.retried()).isTrue();
        assertThat(end.result()).contains("\"replayed\":false");
    }

    @Test
    void row3WriteAfterEffectIsReplayedNotCreatedAgain() throws Exception {
        CoreProcess core = crashed(Script.ADD_ITEM, "wardrobe_add_item", "after_effect", Map.of());
        assertThat(l6.stat("items_created")).isEqualTo(1);

        assertExit(core.run("", "resume"), 0);

        assertEffects("3", "items_created", 1);
        assertThat(finished(core, 1).result()).contains("\"replayed\":true");
    }

    @Test
    void row4SendIsCheckedAndRepeatedAfterBegin() throws Exception {
        CoreProcess core = crashed(Script.SEND, "outfit_send", "after_begin", Map.of());
        assertThat(l6.stat("send_attempts")).isZero();

        assertExit(core.run("", "resume"), 0);

        assertEffects("4", "messages_sent", 1);
        CallEnd end = finished(core, 1);
        assertThat(end.decidedBy()).isEqualTo(DecidedBy.TOOL);
        assertThat(end.retried()).isTrue();
    }

    @Test
    void row5SendAfterEffectIsClosedByCheck() throws Exception {
        CoreProcess core = crashed(Script.SEND, "outfit_send", "after_effect", Map.of());
        assertThat(l6.stat("messages_sent")).isEqualTo(1);

        assertExit(core.run("", "resume"), 0);

        assertEffects("5", "messages_sent", 1);
        assertThat(l6.stat("send_attempts")).isEqualTo(1);
        CallEnd end = finished(core, 1);
        assertThat(end.decidedBy()).isEqualTo(DecidedBy.CHECK);
        assertThat(end.retried()).isFalse();
    }

    @Test
    void row6SendWithoutCheckWaitsForHumanAndIsNotRepeated() throws Exception {
        Path registry = dir.resolve("registry-nocheck.json");
        try (InputStream in = RegistryLoader.class.getResourceAsStream(RegistryLoader.NO_CHECK)) {
            Files.copy(in, registry);
        }
        CoreProcess core = crashed(Script.SEND, "outfit_send", "after_effect",
                Map.of("CORE_REGISTRY_FILE", registry.toString()));

        CoreProcess.Result waiting = core.run("", "resume");

        assertExit(waiting, 4);
        assertThat(waiting.stdout()).contains("Тренч и белые кеды", "core answer t-1 sent|retry|skip");
        assertThat(core.journal(TASK, JournalEntry.WaitingHuman.class)).hasSize(1);
        assertThat(core.journal(TASK, CallEnd.class)).isEmpty();
        assertExit(core.run("", "answer", TASK, "sent"), 0);
        assertExit(core.run("", "resume"), 0);
        assertEffects("6", "messages_sent", 1);
        assertThat(l6.stat("send_attempts")).isEqualTo(1);
        assertThat(finished(core, 2).decidedBy()).isEqualTo(DecidedBy.HUMAN);
    }

    @Test
    void row7aNewKeyMutationCreatesSecondItem() throws Exception {
        CoreProcess core = crashed(Script.ADD_ITEM, "wardrobe_add_item", "after_effect",
                Map.of("CORE_MUTATION", "new_key_on_retry"));
        assertThat(l6.stat("items_created")).isEqualTo(1);

        assertExit(core.run("", "resume"), 0);

        assertEffects("7a", "items_created", 2);
        finished(core, 1);
    }

    @Test
    void row7bBlindRetryMutationSendsTwice() throws Exception {
        CoreProcess core = crashed(Script.SEND, "outfit_send", "after_effect",
                Map.of("CORE_MUTATION", "blind_retry_irreversible"));
        assertThat(l6.stat("messages_sent")).isEqualTo(1);

        assertExit(core.run("", "resume"), 0);

        assertEffects("7b", "messages_sent", 2);
        finished(core, 1);
    }
}
