package org.example.core.boundary.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.example.core.boundary.fake.FakeModel.call;
import static org.example.core.boundary.usecase.SendFixture.NOW;
import static org.example.core.boundary.usecase.SendFixture.OLD;

import java.util.Map;

import org.example.core.boundary.fake.ScriptedUser;
import org.example.core.boundary.port.ToolOutcome;
import org.example.core.domain.TaskId;
import org.example.core.domain.exit.ExitReason;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.CallStatus;
import org.example.core.domain.journal.JournalEntry.DecidedBy;
import org.junit.jupiter.api.Test;

class ReminderTest {

    private static final TaskId NEW = new TaskId("t-42");

    private final SendFixture core = new SendFixture();

    private SendFixture reminded() {
        core.waiting();
        core.journal.append(new JournalEntry.ReminderShown(OLD, NOW, new TaskId("t-40")));
        return core;
    }

    @Test
    void waitingTaskIsRemindedAfterNewTaskAndAnswerContinuesIt() {
        core.waiting();
        core.model.thenText("итог новой").thenText("итог старой");
        ScriptedUser user = new ScriptedUser("1");

        StartUseCase.Result result = core.start(user).run("t-42", "собери образ");

        assertThat(core.only(JournalEntry.ReminderShown.class))
                .isEqualTo(new JournalEntry.ReminderShown(OLD, NOW, NEW));
        assertThat(user.shown).containsExactly("итог новой", "итог старой");
        assertThat(result.tasks()).extracting(StartUseCase.TaskRun::taskId).containsExactly(NEW, OLD);
        assertThat(core.journal.of(JournalEntry.RunResumed.class)).isEmpty();
        assertThat(core.journal.of(JournalEntry.RunDone.class)).extracting(JournalEntry.RunDone::reason)
                .containsExactly(ExitReason.DONE, ExitReason.DONE);
    }

    @Test
    void remindedTaskIsAutoClosedOnNextTask() {
        core.waiting();
        core.model.thenText("итог 42").thenText("итог 43");
        core.start(new ScriptedUser("")).run("t-42", "собери образ");
        ScriptedUser user = new ScriptedUser();

        StartUseCase.Result result = core.start(user).run("t-43", "ещё образ");

        assertThat(core.only(JournalEntry.CallEnd.class)).isEqualTo(new JournalEntry.CallEnd(OLD, NOW, 1,
                CallStatus.INTERRUPTED, "interrupted; ответа человека нет, исход неизвестен", null,
                DecidedBy.AUTO_CLOSED, false));
        assertThat(core.journal.of(JournalEntry.RunDone.class)).filteredOn(done -> done.taskId().equals(OLD))
                .singleElement().satisfies(done -> assertThat(done.reason()).isEqualTo(ExitReason.AUTO_CLOSED));
        assertThat(user.asked).isEmpty();
        assertThat(user.shown).containsExactly(
                "Задача t-41 закрыта автоматически, исход отправки неизвестен", "итог 43");
        assertThat(result.exitCode()).isZero();
    }

    @Test
    void resumeDoesNotAutoClose() {
        reminded();
        int written = core.journal.entries.size();

        StartUseCase.Result result = core.start(new ScriptedUser()).resume();

        assertThat(core.journal.entries).hasSize(written);
        assertThat(result.tasks()).isEmpty();
    }

    @Test
    void autoCloseDoesNotResend() {
        reminded();
        core.model.thenText("итог новой");

        core.start(new ScriptedUser()).run("t-42", "собери образ");

        assertThat(core.tools.invocations).isEmpty();
        assertThat(core.model.calls()).isEqualTo(1);
    }

    @Test
    void autoCloseIsFinishedAfterCrashBetweenCallEndAndRunDone() {
        reminded();
        core.journal.append(new JournalEntry.CallEnd(OLD, NOW, 1, CallStatus.INTERRUPTED, "interrupted", null,
                DecidedBy.AUTO_CLOSED, false));
        core.model.thenText("итог новой");

        core.start(new ScriptedUser()).run("t-42", "собери образ");

        assertThat(core.journal.of(JournalEntry.CallEnd.class)).hasSize(1);
        assertThat(core.journal.of(JournalEntry.RunDone.class)).extracting(JournalEntry.RunDone::reason)
                .containsExactly(ExitReason.AUTO_CLOSED, ExitReason.DONE);
    }

    @Test
    void taskWaitingFromThisRunIsReminded() {
        core.tools.then(new ToolOutcome.Unknown("timeout"));
        core.model.thenCalls(call("c1", "outfit_send", Map.of("text", "образ"))).thenText("итог");
        ScriptedUser user = new ScriptedUser("", "1");

        StartUseCase.Result result = core.start(user).run("t-42", "отправь образ");

        assertThat(user.asked).hasSize(2);
        assertThat(core.only(JournalEntry.ReminderShown.class))
                .isEqualTo(new JournalEntry.ReminderShown(NEW, NOW, NEW));
        assertThat(result.exitCode()).isZero();
        assertThat(core.only(JournalEntry.RunDone.class).reason()).isEqualTo(ExitReason.DONE);
    }

    @Test
    void withoutTerminalThereIsNoReminderAndNoAutoClose() {
        core.waiting();
        core.model.thenText("итог 42").thenText("итог 43");

        core.start(new ScriptedUser(false)).run("t-42", "собери образ");
        core.start(new ScriptedUser(false)).run("t-43", "ещё образ");

        assertThat(core.journal.of(JournalEntry.ReminderShown.class)).isEmpty();
        assertThat(core.journal.of(JournalEntry.CallEnd.class)).isEmpty();
        assertThat(core.journal.of(JournalEntry.RunDone.class)).hasSize(2);
    }
}
