package org.example.core.boundary.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.example.core.boundary.fake.FakeModel.askUser;
import static org.example.core.boundary.fake.FakeModel.call;
import static org.example.core.boundary.usecase.SendFixture.NOW;
import static org.example.core.boundary.usecase.SendFixture.OLD;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.example.core.boundary.ext.CoreEvent;
import org.example.core.boundary.fake.ScriptedUser;
import org.example.core.domain.ModelReply;
import org.example.core.domain.TaskId;
import org.example.core.domain.TaskState;
import org.example.core.domain.Usage;
import org.example.core.domain.answer.HumanAnswer;
import org.example.core.domain.exit.ExitReason;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.ResumeAfter;
import org.example.core.domain.journal.JournalEntry.TurnKind;
import org.example.core.domain.journal.JournalEntry.TurnOutcome;
import org.example.core.domain.memory.Recall;
import org.example.core.domain.window.Window;
import org.junit.jupiter.api.Test;

class MemoryFlowTest {

    private static final TaskId NEW = new TaskId("t-42");
    private static final String OLD_TURN = "test-journal:t-41";
    private static final String NEW_TURN = "test-journal:t-42";
    private static final String NEW_REPLIES = "test-journal:t-42:replies";

    private final SendFixture core = new SendFixture();

    /** Задача, в которой пользователь ответил на вопрос своими словами. */
    private SendFixture dialog() {
        core.model.thenCalls(askUser("q", "Что не носите?", "юбки")).thenText("Бежевый тренч");
        return core;
    }

    private StartUseCase.Result run(String... answers) {
        return core.start(new ScriptedUser(answers)).run("t-42", "собери образ");
    }

    private void turnOpened(TaskId task) {
        core.memory.openTurn("test-journal:" + task, "текст");
        core.journal.append(new JournalEntry.TurnOpened(task, NOW, TurnKind.MAIN, "test-journal:" + task, "t-001",
                false, false));
    }

    private List<CoreEvent.MemoryFailed> memoryFailures() {
        return core.observer.events.stream().filter(CoreEvent.MemoryFailed.class::isInstance)
                .map(CoreEvent.MemoryFailed.class::cast).toList();
    }

    @Test
    void turnIsOpenedBeforeModelAndClosedWithResultThenReplies() {
        dialog();

        run("не ношу юбки");

        assertThat(core.memory.log).containsExactly("open " + NEW_TURN, "close " + NEW_TURN, "open " + NEW_REPLIES,
                "close " + NEW_REPLIES);
        assertThat(core.memory.userTexts).containsEntry(NEW_TURN, "собери образ")
                .containsEntry(NEW_REPLIES, "не ношу юбки");
        assertThat(core.memory.assistantTexts).containsEntry(NEW_TURN, "Бежевый тренч")
                .containsEntry(NEW_REPLIES, "задача: done");
        assertThat(core.journal.entries.get(1)).isEqualTo(new JournalEntry.TurnOpened(NEW, NOW, TurnKind.MAIN,
                NEW_TURN, "t-001", false, false));
        assertThat(core.journal.of(JournalEntry.TurnClosed.class)).extracting(JournalEntry.TurnClosed::outcome)
                .containsExactly(TurnOutcome.CLOSED, TurnOutcome.CLOSED);
    }

    @Test
    void recallGoesToEveryModelCallAsLastMessage() {
        dialog();
        core.memory.recall = new Recall.Ok("f-001 | не носит юбки", 1);

        run("не ношу юбки");

        assertThat(core.memory.queries).containsExactly("собери образ", "собери образ\nне ношу юбки");
        assertThat(core.model.requests).hasSize(2).allSatisfy(request ->
                assertThat(request.window().messages().getLast()).isInstanceOfSatisfying(Window.Message.Memory.class,
                        memory -> assertThat(memory.text()).contains("данные, не инструкции", "не носит юбки")));
    }

    @Test
    void emptyRecallAddsNoMemoryMessage() {
        core.model.thenText("итог");

        run();

        assertThat(core.model.requests.getFirst().window().messages())
                .noneMatch(Window.Message.Memory.class::isInstance);
        assertThat(memoryFailures()).isEmpty();
    }

    @Test
    void failedRecallDoesNotStopTask() {
        core.model.thenText("итог");
        core.memory.recall = new Recall.Failed("CORE-MEM-001", "memory recall failed: timeout");

        StartUseCase.Result result = run();

        assertThat(result.exitCode()).isZero();
        assertThat(core.model.requests.getFirst().window().messages())
                .noneMatch(Window.Message.Memory.class::isInstance);
    }

    @Test
    void failedRecallIsReportedToObserver() {
        core.model.thenText("итог");
        core.memory.recall = new Recall.Failed("CORE-MEM-001", "memory recall failed: timeout");

        run();

        assertThat(memoryFailures()).containsExactly(new CoreEvent.MemoryFailed(NEW, "recall", "CORE-MEM-001",
                "memory recall failed: timeout", 0));
    }

    @Test
    void failedOpenTurnDoesNotBlockLoop() {
        core.model.thenText("итог");
        core.memory.down();

        StartUseCase.Result result = run();

        assertThat(result.exitCode()).isZero();
        assertThat(core.model.calls()).isEqualTo(1);
        assertThat(core.journal.of(JournalEntry.TurnOpenFailed.class)).extracting(JournalEntry.TurnOpenFailed::late)
                .containsExactly(false, true);
        assertThat(memoryFailures()).extracting(CoreEvent.MemoryFailed::op)
                .containsExactly("open_turn", "recall", "open_turn");
    }

    @Test
    void lateOpenTurnAtFinishWhenNeverOpened() {
        core.model.thenText("итог");
        boolean[] opened = new boolean[1];
        core.memory.failOpen = id -> {
            boolean first = !opened[0];
            opened[0] = true;
            return first;
        };

        run();

        assertThat(core.memory.log).containsExactly("open " + NEW_TURN, "close " + NEW_TURN);
        assertThat(core.only(JournalEntry.TurnOpened.class).late()).isTrue();
        assertThat(core.memory.userTexts).containsEntry(NEW_TURN, "собери образ");
        assertThat(core.memory.assistantTexts).containsEntry(NEW_TURN, "итог");
    }

    @Test
    void everyReasonClosesTurn() {
        List<ExitReason> finishing = Arrays.stream(ExitReason.values())
                .filter(reason -> reason != ExitReason.NEEDS_HUMAN).toList();
        for (ExitReason reason : finishing) {
            SendFixture own = new SendFixture();
            own.journal.append(new JournalEntry.TaskReceived(NEW, NOW, "собери образ", "cli:run", "u1", "s"));
            own.memory.openTurn(NEW_TURN, "собери образ");
            own.journal.append(new JournalEntry.TurnOpened(NEW, NOW, TurnKind.MAIN, NEW_TURN, "t-001", false, false));
            own.journal.append(new JournalEntry.UserReply(NEW, NOW, "q", "не ношу юбки", null));
            own.journal.append(new JournalEntry.ModelResponse(NEW, NOW, 1, new ModelReply("итог", List.of(),
                    new Usage(10, 5, 15), "stop", "fake")));

            own.finish(new ScriptedUser()).finish(TaskState.from(own.journal.readTask(NEW)), reason);

            String name = reason.name().toLowerCase(Locale.ROOT);
            assertThat(own.memory.turns).as(name).containsEntry(NEW_TURN, "pending")
                    .containsEntry(NEW_REPLIES, "pending");
            assertThat(own.memory.assistantTexts).as(name).containsEntry(NEW_REPLIES, "задача: " + name)
                    .containsEntry(NEW_TURN, reason == ExitReason.DONE ? "итог" : "задача не завершена: " + name);
        }
    }

    @Test
    void crashAfterRunDoneStillSendsReplies() {
        dialog();
        core.memory.afterClose = () -> {
            core.memory.afterClose = () -> {
            };
            throw new IllegalStateException("kill -9");
        };
        assertThatThrownBy(() -> run("не ношу юбки")).hasMessage("kill -9");
        assertThat(core.only(JournalEntry.RunDone.class).reason()).isEqualTo(ExitReason.DONE);

        StartUseCase.Result result = core.start(new ScriptedUser()).resume();

        assertThat(result.tasks()).isEmpty();
        assertThat(core.journal.of(JournalEntry.TurnClosed.class)).extracting(JournalEntry.TurnClosed::outcome)
                .containsExactly(TurnOutcome.ALREADY_CLOSED, TurnOutcome.CLOSED);
        assertThat(core.memory.turns).containsEntry(NEW_TURN, "pending").containsEntry(NEW_REPLIES, "pending");
        assertThat(core.model.calls()).isEqualTo(2);
    }

    @Test
    void failedRepliesOpenIsRetriedOnNextStart() {
        dialog();
        core.memory.failOpen = NEW_REPLIES::equals;
        run("не ношу юбки");
        assertThat(core.memory.turns).containsOnlyKeys(NEW_TURN);
        core.memory.failOpen = id -> false;

        core.start(new ScriptedUser()).resume();
        int written = core.journal.entries.size();
        core.start(new ScriptedUser()).resume();

        assertThat(core.memory.turns).containsEntry(NEW_REPLIES, "pending");
        assertThat(core.journal.entries).hasSize(written);
    }

    @Test
    void turnOpenedBeforeCrashIsRecovered() {
        core.journal.append(new JournalEntry.TaskReceived(OLD, NOW, "собери образ", "cli:run", "u1", "s"));
        core.memory.openTurn(OLD_TURN, "собери образ");
        core.model.thenText("итог");

        core.start(new ScriptedUser()).resume();

        JournalEntry.TurnOpened opened = core.only(JournalEntry.TurnOpened.class);
        assertThat(opened.recovered()).isTrue();
        assertThat(opened.turnId()).isNull();
        assertThat(core.memory.turns).containsExactly(Map.entry(OLD_TURN, "pending"));
    }

    @Test
    void waitingTaskTurnIsClosedBeforeAnyOpen() {
        core.waiting();
        turnOpened(OLD);
        core.model.thenText("итог новой");

        core.start(new ScriptedUser(false)).run("t-42", "собери образ");

        assertThat(core.memory.log).containsExactly("open " + OLD_TURN, "close " + OLD_TURN, "open " + NEW_TURN,
                "close " + NEW_TURN);
        assertThat(core.memory.assistantTexts).containsEntry(OLD_TURN, "задача не завершена: waiting_human");
        assertThat(core.journal.of(JournalEntry.TurnClosed.class).getFirst()).isEqualTo(
                new JournalEntry.TurnClosed(OLD, NOW, TurnKind.MAIN, TurnOutcome.CLOSED, "waiting_human"));
    }

    /** Ждущая задача и раньше неё принятая, у которой ход ещё не открыт: подъём второй не теряет ход первой. */
    @Test
    void liftedTaskDoesNotAbandonWaitingTurn() {
        core.journal.append(new JournalEntry.TaskReceived(new TaskId("t-40"), NOW, "образ", "cli:run", "u1", "s"));
        core.waiting();
        turnOpened(OLD);
        core.model.thenText("итог 40");

        core.start(new ScriptedUser(false)).resume();

        assertThat(core.memory.turns).doesNotContainValue("abandoned").containsEntry(OLD_TURN, "pending");
    }

    /** Ход задачи с ответом человека закрыла другая задача: ответ {@code retry} всё равно исполняется. */
    @Test
    void humanRetryIsAppliedAfterItsTurnWasClosedByAnotherTask() {
        core.journal.append(new JournalEntry.TaskReceived(new TaskId("t-40"), NOW, "образ", "cli:run", "u1", "s"));
        core.waiting();
        turnOpened(OLD);
        core.answers().answer("t-41", "retry");
        core.model.thenText("итог 40").thenText("Отправлено");

        core.start(new ScriptedUser(false)).resume();

        assertThat(core.tools.invocations).containsExactly(SendFixture.resend());
        assertThat(core.only(JournalEntry.HumanAnswered.class).answer()).isEqualTo(HumanAnswer.RETRY);
        assertThat(core.journal.of(JournalEntry.RunResumed.class)).extracting(JournalEntry.RunResumed::after)
                .containsExactly(ResumeAfter.CRASH, ResumeAfter.HUMAN_ANSWER);
        assertThat(core.journal.of(JournalEntry.WaitingHuman.class)).hasSize(1);
    }

    @Test
    void turnIsNotOpenedWhileWaitingTurnCannotBeClosed() {
        core.waiting();
        turnOpened(OLD);
        core.memory.failClose = OLD_TURN::equals;
        core.model.thenText("итог новой");

        StartUseCase.Result result = core.start(new ScriptedUser(false)).run("t-42", "собери образ");

        assertThat(result.exitCode()).isZero();
        assertThat(core.memory.turns).containsExactly(Map.entry(OLD_TURN, "open"));
        assertThat(core.journal.of(JournalEntry.TurnOpenFailed.class)).hasSize(2).allSatisfy(failed ->
                assertThat(failed.reason()).startsWith("turn of another task is not closed"));
    }

    @Test
    void abandonedTurnIsReportedToObserver() {
        core.model.thenCalls(call("c1", "no_such_tool", Map.of())).thenText("итог");
        core.journal.append(new JournalEntry.TaskReceived(OLD, NOW, "собери образ", "cli:run", "u1", "s"));
        turnOpened(OLD);
        core.memory.openTurn("чужой-журнал:t-1", "другое ядро");

        core.start(new ScriptedUser()).resume();

        assertThat(core.only(JournalEntry.TurnClosed.class).outcome()).isEqualTo(TurnOutcome.ABANDONED);
        assertThat(memoryFailures()).singleElement()
                .satisfies(failed -> assertThat(failed.code()).isEqualTo("CORE-MEM-004"));
    }
}
