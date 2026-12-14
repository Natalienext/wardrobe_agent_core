package org.example.core.boundary.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.example.core.boundary.fake.FakeModel.askUser;
import static org.example.core.boundary.fake.FakeModel.call;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import org.example.core.boundary.ext.CoreEvent;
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
import org.example.core.domain.ToolCall;
import org.example.core.domain.Usage;
import org.example.core.domain.exit.ExitPolicy;
import org.example.core.domain.exit.ExitReason;
import org.example.core.domain.exit.Limits;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.SkipReason;
import org.example.core.domain.recovery.ClassRecoveryPolicy;
import org.example.core.domain.tool.ToolRegistry;
import org.example.core.domain.window.SystemPrompt;
import org.example.core.domain.window.Window;
import org.example.core.domain.window.WindowBudget;
import org.junit.jupiter.api.Test;

class StepLoopTest {

    private static final Instant NOW = Instant.parse("2026-12-13T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final TaskId TASK = new TaskId("t-42");

    private final InMemoryJournal journal = new InMemoryJournal();
    private final FakeModel model = new FakeModel();
    private final FakeMemory memory = new FakeMemory();
    private final RecordingObserver observer = new RecordingObserver();

    private StepLoop loop(ScriptedUser user, Limits limits) {
        return loop(user, limits, observer);
    }

    private StepLoop loop(ScriptedUser user, Limits limits, RecordingObserver observer) {
        TurnOps turnOps = new TurnOps(journal, memory, observer, CLOCK);
        FinishTask finish = new FinishTask(journal, user, turnOps, observer, CLOCK);
        RecoverCall recover = new RecoverCall(journal, new FakeToolPort(), new ToolRegistry(List.of()),
                new ClassRecoveryPolicy(), observer, Duration.ofSeconds(20), CLOCK);
        ExecuteCall execute = new ExecuteCall(journal, new FakeToolPort(), new UserConfirmHook(user), recover, observer,
                Duration.ofSeconds(20), CLOCK);
        return new StepLoop(journal, model, memory, user, new ToolRegistry(List.of()), List.of(), new ExitPolicy(limits),
                new WindowBudget(100_000, 10_000), finish, execute, recover, turnOps, observer,
                SystemPrompt.load(), CLOCK);
    }

    private static Limits limits() {
        return new Limits(20, 100_000, 3, 5);
    }

    private void received() {
        journal.append(new JournalEntry.TaskReceived(TASK, NOW, "собери образ на прогулку", "cli:run", "u1",
                "core-t-42"));
    }

    @Test
    void textWithoutCallsFinishesWithDone() {
        received();
        model.thenText("Бежевый тренч и джинсы");
        ScriptedUser user = new ScriptedUser();

        StepLoop.Outcome outcome = loop(user, limits()).run(TASK);

        assertThat(outcome).isEqualTo(new StepLoop.Outcome.Finished(ExitReason.DONE));
        JournalEntry.RunDone done = journal.of(JournalEntry.RunDone.class).getFirst();
        assertThat(done.reason()).isEqualTo(ExitReason.DONE);
        assertThat(done.finalText()).isEqualTo("Бежевый тренч и джинсы");
        assertThat(user.shown).containsExactly("Бежевый тренч и джинсы");
    }

    @Test
    void modelCallLimitStopsWithMaxTurns() {
        received();
        model.thenCalls(call("c1", "wardrobe_delete", Map.of()))
                .thenCalls(call("c2", "wardrobe_delete", Map.of()))
                .thenCalls(call("c3", "wardrobe_delete", Map.of()));

        StepLoop.Outcome outcome = loop(new ScriptedUser(), new Limits(3, 100_000, 100, 5)).run(TASK);

        assertThat(outcome).isEqualTo(new StepLoop.Outcome.Finished(ExitReason.MAX_TURNS));
        assertThat(model.calls()).isEqualTo(3);
    }

    @Test
    void unknownToolIsNotRunAndModelGetsError() {
        received();
        model.thenCalls(call("c1", "wardrobe_delete", Map.of("id", 7))).thenText("Удалять не умею");

        loop(new ScriptedUser(), limits()).run(TASK);

        JournalEntry.CallSkipped skipped = journal.of(JournalEntry.CallSkipped.class).getFirst();
        assertThat(skipped.reason()).isEqualTo(SkipReason.UNKNOWN_TOOL);
        assertThat(lastToolMessage(1)).contains("CORE-TOOL-001").contains("unknown tool wardrobe_delete");
        assertThat(journal.of(JournalEntry.CallBegin.class)).isEmpty();
    }

    @Test
    void nonJsonArgumentsAreSkippedAsInvalid() {
        received();
        model.thenCalls(new ToolCall("c1", "ask_user", "не json", null)).thenText("итог");

        loop(new ScriptedUser(), limits()).run(TASK);

        assertThat(journal.of(JournalEntry.CallSkipped.class).getFirst().reason()).isEqualTo(SkipReason.INVALID_ARGS);
        assertThat(lastToolMessage(1)).contains("CORE-TOOL-002");
        assertThat(journal.of(JournalEntry.QuestionAsked.class)).isEmpty();
    }

    @Test
    void askUserOffSchemaIsSkippedAsInvalid() {
        received();
        model.thenCalls(call("c1", "ask_user", Map.of("options", List.of("а"))))
                .thenCalls(call("c2", "ask_user", Map.of("question", "?", "options", List.of("1", "2", "3", "4", "5",
                        "6"))))
                .thenText("итог");
        ScriptedUser user = new ScriptedUser();

        loop(user, limits()).run(TASK);

        assertThat(journal.of(JournalEntry.CallSkipped.class)).extracting(JournalEntry.CallSkipped::reason)
                .containsExactly(SkipReason.INVALID_ARGS, SkipReason.INVALID_ARGS);
        assertThat(user.asked).isEmpty();
    }

    @Test
    void truncatedReplyIsNotExecuted() {
        received();
        model.then(new ModelReply("", List.of(askUser("c1", "Какого цвета?", "бежевый")), new Usage(10, 5, 15),
                "length", "fake")).thenText("итог");
        ScriptedUser user = new ScriptedUser();

        loop(user, limits()).run(TASK);

        assertThat(journal.of(JournalEntry.CallSkipped.class).getFirst().reason()).isEqualTo(SkipReason.TRUNCATED);
        assertThat(lastToolMessage(1)).contains("CORE-MDL-003").contains("length");
        assertThat(user.asked).isEmpty();
    }

    @Test
    void emptyReplyCountsAsError() {
        received();
        model.thenText("").thenText("");

        StepLoop.Outcome outcome = loop(new ScriptedUser(), new Limits(20, 100_000, 2, 5)).run(TASK);

        assertThat(outcome).isEqualTo(new StepLoop.Outcome.Finished(ExitReason.ERRORS_IN_ROW));
        assertThat(model.calls()).isEqualTo(2);
    }

    @Test
    void userReplyResetsErrors() {
        received();
        model.thenCalls(call("c1", "wardrobe_delete", Map.of()))
                .thenCalls(askUser("c2", "Какого цвета?", "бежевый"))
                .thenCalls(call("c3", "wardrobe_delete", Map.of()))
                .thenText("итог");

        StepLoop.Outcome outcome = loop(new ScriptedUser("1"), new Limits(20, 100_000, 2, 5)).run(TASK);

        assertThat(outcome).isEqualTo(new StepLoop.Outcome.Finished(ExitReason.DONE));
    }

    @Test
    void askUserWritesQuestionThenReplyWithOptionText() {
        received();
        model.thenCalls(askUser("c1", "Какого цвета?", "бежевый", "чёрный")).thenText("итог");
        ScriptedUser user = new ScriptedUser("2");

        loop(user, limits()).run(TASK);

        assertThat(user.asked).containsExactly("Какого цвета?\n1 — бежевый\n2 — чёрный");
        JournalEntry.UserReply reply = journal.of(JournalEntry.UserReply.class).getFirst();
        assertThat(reply.text()).isEqualTo("2");
        assertThat(reply.option()).isEqualTo("чёрный");
        assertThat(journal.entries.indexOf(journal.of(JournalEntry.QuestionAsked.class).getFirst()))
                .isLessThan(journal.entries.indexOf(reply));
        assertThat(lastToolMessage(1)).isEqualTo("чёрный");
    }

    @Test
    void emptyAnswerIsAskedAgain() {
        received();
        model.thenCalls(askUser("c1", "Какого цвета?", "бежевый")).thenText("итог");
        ScriptedUser user = new ScriptedUser("", "  ", "бежевый с поясом");

        loop(user, limits()).run(TASK);

        assertThat(user.asked).hasSize(3);
        assertThat(journal.of(JournalEntry.QuestionAsked.class)).hasSize(1);
        assertThat(journal.of(JournalEntry.UserReply.class)).singleElement()
                .satisfies(reply -> assertThat(reply.option()).isNull());
    }

    @Test
    void unansweredQuestionIsAskedAgain() {
        received();
        journal.append(new JournalEntry.ModelResponse(TASK, NOW, 1, new ModelReply("",
                List.of(askUser("c1", "Какого цвета?", "бежевый")), new Usage(10, 5, 15), "tool_calls", "fake")));
        journal.append(new JournalEntry.QuestionAsked(TASK, NOW, "c1", "Какого цвета?", List.of("бежевый")));
        model.thenText("итог");
        ScriptedUser user = new ScriptedUser("1");

        loop(user, limits()).run(TASK);

        assertThat(user.asked).containsExactly("Какого цвета?\n1 — бежевый");
        assertThat(journal.of(JournalEntry.QuestionAsked.class)).hasSize(1);
        assertThat(journal.of(JournalEntry.UserReply.class).getFirst().option()).isEqualTo("бежевый");
        assertThat(model.calls()).isEqualTo(1);
    }

    @Test
    void replyWithoutUsageStopsWithMdl002() {
        received();
        model.thenThrow(new CoreException("CORE-MDL-002", "model reply without usage"));

        StepLoop.Outcome outcome = loop(new ScriptedUser(), limits()).run(TASK);

        assertThat(outcome).isEqualTo(new StepLoop.Outcome.Stopped("CORE-MDL-002"));
        assertThat(journal.of(JournalEntry.ModelResponse.class)).isEmpty();
        assertThat(journal.of(JournalEntry.RunStopped.class)).singleElement()
                .satisfies(stopped -> assertThat(stopped.code()).isEqualTo("CORE-MDL-002"));
        assertThat(journal.of(JournalEntry.RunDone.class)).isEmpty();
    }

    @Test
    void modelUnavailableWritesRunStoppedWithoutRunDone() {
        received();
        model.thenThrow(new ModelUnavailableException("timeout"));

        StepLoop.Outcome outcome = loop(new ScriptedUser(), limits()).run(TASK);

        assertThat(outcome).isEqualTo(new StepLoop.Outcome.Stopped("CORE-MDL-001"));
        assertThat(journal.of(JournalEntry.RunStopped.class).getFirst().reason()).isEqualTo("model_unavailable");
        assertThat(journal.of(JournalEntry.RunDone.class)).isEmpty();
    }

    @Test
    void journaledModelReplyIsNotRequestedAgain() {
        received();
        journal.append(new JournalEntry.ModelResponse(TASK, NOW, 1, new ModelReply("",
                List.of(call("c1", "wardrobe_delete", Map.of())), new Usage(10, 5, 15), "tool_calls", "fake")));

        StepLoop.Outcome outcome = loop(new ScriptedUser(), new Limits(1, 100_000, 3, 5)).run(TASK);

        assertThat(model.calls()).isZero();
        assertThat(journal.of(JournalEntry.CallSkipped.class).getFirst().toolCallId()).isEqualTo("c1");
        assertThat(outcome).isEqualTo(new StepLoop.Outcome.Finished(ExitReason.MAX_TURNS));
    }

    @Test
    void observerExceptionDoesNotStopLoop() {
        received();
        model.thenCalls(askUser("c1", "Какого цвета?", "бежевый")).thenText("итог");
        RecordingObserver failing = new RecordingObserver(true);

        StepLoop.Outcome outcome = loop(new ScriptedUser("1"), limits(), failing).run(TASK);

        assertThat(outcome).isEqualTo(new StepLoop.Outcome.Finished(ExitReason.DONE));
        assertThat(failing.events).hasAtLeastOneElementOfType(CoreEvent.ModelCalled.class)
                .hasAtLeastOneElementOfType(CoreEvent.TaskFinished.class);
    }

    @Test
    void windowStartsWithTaskAndPairsEveryCallWithResult() {
        received();
        model.thenCalls(askUser("c1", "Какого цвета?", "бежевый")).thenText("итог");

        loop(new ScriptedUser("1"), limits()).run(TASK);

        Window window = model.requests.get(1).window();
        assertThat(window.system().text()).startsWith("Ты стилист");
        assertThat(window.messages()).extracting(Object::getClass).map(Class::getSimpleName)
                .containsExactly("User", "Assistant", "Tool");
        assertThat(((Window.Message.User) window.messages().getFirst()).text()).isEqualTo("собери образ на прогулку");
        assertThat(model.requests.get(1).tools()).extracting(tool -> tool.name()).containsExactly("ask_user");
    }

    private String lastToolMessage(int request) {
        List<Window.Message> messages = model.requests.get(request).window().messages();
        return messages.stream().filter(Window.Message.Tool.class::isInstance).map(Window.Message.Tool.class::cast)
                .reduce((first, second) -> second).orElseThrow().text();
    }
}
