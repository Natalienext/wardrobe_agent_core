package org.example.core.boundary.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.example.core.boundary.fake.FakeModel.askUser;
import static org.example.core.boundary.fake.FakeModel.call;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.example.core.boundary.ext.UserConfirmHook;
import org.example.core.boundary.fake.FakeMemory;
import org.example.core.boundary.fake.FakeModel;
import org.example.core.boundary.fake.FakeToolPort;
import org.example.core.boundary.fake.InMemoryJournal;
import org.example.core.boundary.fake.RecordingObserver;
import org.example.core.boundary.fake.ScriptedUser;
import org.example.core.boundary.port.ModelUnavailableException;
import org.example.core.domain.CoreException;
import org.example.core.domain.ModelReply;
import org.example.core.domain.TaskId;
import org.example.core.domain.Usage;
import org.example.core.domain.exit.ExitPolicy;
import org.example.core.domain.exit.ExitReason;
import org.example.core.domain.exit.Limits;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.CallStatus;
import org.example.core.domain.journal.JournalEntry.DecidedBy;
import org.example.core.domain.journal.JournalEntry.ResumeAfter;
import org.example.core.domain.recovery.ClassRecoveryPolicy;
import org.example.core.domain.tool.ToolClass;
import org.example.core.domain.tool.ToolRegistry;
import org.example.core.domain.tool.ToolSpec;
import org.example.core.domain.window.SystemPrompt;
import org.example.core.domain.window.WindowBudget;
import org.junit.jupiter.api.Test;

class StartUseCaseTest {

    private static final Instant NOW = Instant.parse("2026-12-13T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final TaskId OLD = new TaskId("t-41");
    private static final ToolRegistry REGISTRY = new ToolRegistry(List.of(
            new ToolSpec("wardrobe_search", ToolClass.READ, Optional.empty(), false, null, true)));

    private final InMemoryJournal journal = new InMemoryJournal();
    private final FakeModel model = new FakeModel();
    private final FakeMemory memory = new FakeMemory();
    private final FakeToolPort tools = new FakeToolPort();
    private final RecordingObserver observer = new RecordingObserver();

    private StartUseCase start(ScriptedUser user, Limits limits) {
        ExitPolicy policy = new ExitPolicy(limits);
        TurnOps turnOps = new TurnOps(journal, memory, observer, CLOCK);
        FinishTask finish = new FinishTask(journal, user, turnOps, observer, CLOCK);
        RecoverCall recover = new RecoverCall(journal, tools, REGISTRY, new ClassRecoveryPolicy(),
                observer, Duration.ofSeconds(20), CLOCK);
        ExecuteCall execute = new ExecuteCall(journal, tools, new UserConfirmHook(user), recover, observer,
                Duration.ofSeconds(20), CLOCK);
        StepLoop loop = new StepLoop(journal, model, memory, user, REGISTRY, tools.listTools(), policy,
                new WindowBudget(100_000, 10_000), finish, execute, recover, turnOps, observer,
                SystemPrompt.load(), CLOCK);
        return new StartUseCase(journal, loop, finish, turnOps, policy, user, "u1", CLOCK);
    }

    private StartUseCase start(ScriptedUser user) {
        return start(user, new Limits(20, 100_000, 3, 5));
    }

    private void received(TaskId task) {
        journal.append(new JournalEntry.TaskReceived(task, NOW, "старая задача", "cli:run", "u1", "core-" + task));
    }

    private void searchReply(TaskId task, int step, String callId) {
        journal.append(new JournalEntry.ModelResponse(task, NOW, step, new ModelReply("",
                List.of(call(callId, "wardrobe_search", Map.of())), new Usage(10, 5, 15), "tool_calls", "fake")));
    }

    private void assertCode(String code, Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOfSatisfying(CoreException.class, e -> assertThat(e.code()).isEqualTo(code));
    }

    @Test
    void runWritesTaskReceivedAndRunsLoop() {
        model.thenText("Бежевый тренч");

        StartUseCase.Result result = start(new ScriptedUser()).run("t-42", "  собери образ  ");

        JournalEntry.TaskReceived received = journal.of(JournalEntry.TaskReceived.class).getFirst();
        assertThat(received.text()).isEqualTo("собери образ");
        assertThat(received.source()).isEqualTo("cli:run");
        assertThat(received.userId()).isEqualTo("u1");
        assertThat(received.sessionId()).isEqualTo("core-t-42");
        assertThat(result.exitCode()).isZero();
        assertThat(journal.of(JournalEntry.RunResumed.class)).isEmpty();
    }

    @Test
    void duplicateTaskIdIsRejected() {
        model.thenText("итог");
        start(new ScriptedUser()).run("t-42", "собери образ");
        int written = journal.entries.size();

        assertThatThrownBy(() -> start(new ScriptedUser()).run("t-42", "ещё раз"))
                .isInstanceOfSatisfying(CoreException.class, e -> {
                    assertThat(e.code()).isEqualTo("CORE-CLI-001");
                    assertThat(e.getMessage()).isEqualTo("task t-42 already exists (done: done)");
                });
        assertThat(journal.entries).hasSize(written);
        assertThat(model.calls()).isEqualTo(1);
    }

    @Test
    void invalidIdOrTextWritesNothing() {
        received(OLD);
        searchReply(OLD, 1, "c1");

        assertCode("CORE-CLI-005", () -> start(new ScriptedUser()).run("t 42", "собери образ"));
        assertCode("CORE-CLI-006", () -> start(new ScriptedUser()).run("t-42", "   "));
        assertCode("CORE-CLI-001", () -> start(new ScriptedUser()).run("t-41", "собери образ"));
        assertThat(journal.entries).hasSize(2);
        assertThat(tools.invocations).isEmpty();
    }

    @Test
    void journaledModelReplyIsNotRequestedAgain() {
        received(OLD);
        searchReply(OLD, 1, "c1");
        model.thenText("Вот образ");

        StartUseCase.Result result = start(new ScriptedUser()).resume();

        assertThat(tools.invocations).singleElement().satisfies(call -> assertThat(call.tool())
                .isEqualTo("wardrobe_search"));
        assertThat(model.calls()).isEqualTo(1);
        assertThat(journal.of(JournalEntry.RunResumed.class)).singleElement()
                .isEqualTo(new JournalEntry.RunResumed(OLD, NOW, 1, ResumeAfter.CRASH));
        assertThat(journal.entries.indexOf(journal.of(JournalEntry.RunResumed.class).getFirst()))
                .isLessThan(journal.entries.indexOf(journal.of(JournalEntry.CallBegin.class).getFirst()));
        assertThat(result.tasks()).containsExactly(new StartUseCase.TaskRun(OLD,
                new StepLoop.Outcome.Finished(ExitReason.DONE)));
    }

    @Test
    void questionIsAskedAgainAfterRestart() {
        received(OLD);
        journal.append(new JournalEntry.ModelResponse(OLD, NOW, 1, new ModelReply("",
                List.of(askUser("q", "Какого цвета?", "бежевый")), new Usage(10, 5, 15), "tool_calls", "fake")));
        journal.append(new JournalEntry.QuestionAsked(OLD, NOW, "q", "Какого цвета?", List.of("бежевый")));
        model.thenText("Бежевый тренч");
        ScriptedUser user = new ScriptedUser("1");

        start(user).resume();

        assertThat(user.asked).containsExactly("Какого цвета?\n1 — бежевый");
        assertThat(journal.of(JournalEntry.QuestionAsked.class)).hasSize(1);
        assertThat(journal.of(JournalEntry.UserReply.class).getFirst().option()).isEqualTo("бежевый");
        assertThat(journal.of(JournalEntry.RunResumed.class)).isEmpty();
    }

    @Test
    void parkedTaskIsNotResumed() {
        received(OLD);
        for (int i = 1; i <= 5; i++) {
            journal.append(new JournalEntry.RunResumed(OLD, NOW, i, ResumeAfter.CRASH));
        }
        searchReply(OLD, 1, "c1");
        journal.append(new JournalEntry.CallBegin(OLD, NOW, 1, "c1", "wardrobe_search", ToolClass.READ, Map.of(),
                null));
        journal.append(new JournalEntry.CallEnd(OLD, NOW, 1, CallStatus.OK, "{}", null, DecidedBy.TOOL, false));
        searchReply(OLD, 2, "c2");
        journal.append(new JournalEntry.CallBegin(OLD, NOW, 2, "c2", "wardrobe_search", ToolClass.READ, Map.of(),
                null));
        ScriptedUser user = new ScriptedUser();

        StartUseCase.Result first = start(user).resume();
        StartUseCase.Result second = start(user).resume();

        JournalEntry.RunDone done = journal.of(JournalEntry.RunDone.class).getFirst();
        assertThat(done.reason()).isEqualTo(ExitReason.PARKED);
        assertThat(done.doneCalls()).containsExactly(1);
        assertThat(done.uncertainCalls()).containsExactly(2);
        assertThat(first.exitCode()).isEqualTo(3);
        assertThat(second.tasks()).isEmpty();
        assertThat(journal.of(JournalEntry.RunResumed.class)).hasSize(5);
        assertThat(journal.of(JournalEntry.RunDone.class)).hasSize(1);
        assertThat(model.calls()).isZero();
        assertThat(tools.invocations).isEmpty();
    }

    @Test
    void exitCodeIsOfLastTask() {
        received(OLD);
        searchReply(OLD, 1, "c1");
        model.thenText("итог новой");

        StartUseCase.Result result = start(new ScriptedUser(), new Limits(1, 100_000, 3, 5)).run("t-42",
                "собери образ");

        assertThat(result.tasks()).extracting(StartUseCase.TaskRun::taskId)
                .containsExactly(OLD, new TaskId("t-42"));
        assertThat(result.tasks().getFirst().outcome())
                .isEqualTo(new StepLoop.Outcome.Finished(ExitReason.MAX_TURNS));
        assertThat(result.tasks().getLast().outcome()).isEqualTo(new StepLoop.Outcome.Finished(ExitReason.DONE));
        assertThat(result.exitCode()).isZero();
        assertThat(journal.taskIds()).containsExactly(OLD, new TaskId("t-42"));
    }

    @Test
    void resumesTasksInReceivedOrderAndCodeIsOfLast() {
        TaskId other = new TaskId("t-40");
        received(OLD);
        received(other);
        model.thenText("итог старой").thenThrow(new ModelUnavailableException("timeout"));

        StartUseCase.Result result = start(new ScriptedUser()).resume();

        assertThat(result.tasks()).extracting(StartUseCase.TaskRun::taskId).containsExactly(OLD, other);
        assertThat(result.exitCode()).isEqualTo(StartUseCase.MODEL_UNAVAILABLE);
    }

    @Test
    void restartAfterModelUnavailableIsNotLift() {
        received(OLD);
        journal.append(new JournalEntry.RunStopped(OLD, NOW, "model_unavailable", "CORE-MDL-001"));
        model.thenText("итог");

        StartUseCase.Result result = start(new ScriptedUser()).resume();

        assertThat(result.exitCode()).isZero();
        assertThat(journal.of(JournalEntry.RunResumed.class)).isEmpty();
    }

    @Test
    void resumeWithNothingToDoExitsZero() {
        assertThat(start(new ScriptedUser()).resume().exitCode()).isZero();
        assertThat(journal.entries).isEmpty();
    }
}
