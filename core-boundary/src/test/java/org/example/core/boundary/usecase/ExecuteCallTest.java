package org.example.core.boundary.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.example.core.boundary.fake.FakeModel.call;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.example.core.boundary.ext.AutoConfirmHook;
import org.example.core.boundary.ext.BeforeCallHook;
import org.example.core.boundary.ext.CoreEvent;
import org.example.core.boundary.ext.UserConfirmHook;
import org.example.core.boundary.fake.FakeMemory;
import org.example.core.boundary.fake.FakeModel;
import org.example.core.boundary.fake.FakeToolPort;
import org.example.core.boundary.fake.InMemoryJournal;
import org.example.core.boundary.fake.RecordingObserver;
import org.example.core.boundary.fake.ScriptedUser;
import org.example.core.boundary.port.ToolOutcome;
import org.example.core.domain.ModelReply;
import org.example.core.domain.TaskId;
import org.example.core.domain.ToolCall;
import org.example.core.domain.Usage;
import org.example.core.domain.answer.ConfirmationAnswer;
import org.example.core.domain.exit.ExitPolicy;
import org.example.core.domain.exit.ExitReason;
import org.example.core.domain.exit.Limits;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.CallStatus;
import org.example.core.domain.journal.JournalEntry.SkipReason;
import org.example.core.domain.recovery.ClassRecoveryPolicy;
import org.example.core.domain.tool.ToolClass;
import org.example.core.domain.tool.ToolRegistry;
import org.example.core.domain.tool.ToolSchema;
import org.example.core.domain.tool.ToolSpec;
import org.example.core.domain.window.SystemPrompt;
import org.example.core.domain.window.Window;
import org.example.core.domain.window.WindowBudget;
import org.junit.jupiter.api.Test;

class ExecuteCallTest {

    private static final Instant NOW = Instant.parse("2026-12-13T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final TaskId TASK = new TaskId("t-42");
    private static final ToolRegistry REGISTRY = new ToolRegistry(List.of(
            new ToolSpec("wardrobe_search", ToolClass.READ, Optional.empty(), false, null, true),
            new ToolSpec("wardrobe_add_item", ToolClass.WRITE_KEYED, Optional.empty(), true, "idempotency_key",
                    true)));
    private static final Map<String, Object> TRENCH = Map.of("description", "тренч", "type", "OUTERWEAR",
            "colors", List.of("BEIGE"), "season", "UNIVERSAL");

    private final InMemoryJournal journal = new InMemoryJournal();
    private final FakeModel model = new FakeModel();
    private final FakeMemory memory = new FakeMemory();
    private final FakeToolPort tools = new FakeToolPort();
    private final RecordingObserver observer = new RecordingObserver();

    private StepLoop loop(ScriptedUser user, BeforeCallHook hook, Limits limits) {
        TurnOps turnOps = new TurnOps(journal, memory, observer, CLOCK);
        FinishTask finish = new FinishTask(journal, user, turnOps, observer, CLOCK);
        RecoverCall recover = new RecoverCall(journal, tools, REGISTRY, new ClassRecoveryPolicy(),
                observer, Duration.ofSeconds(20), CLOCK);
        ExecuteCall execute = new ExecuteCall(journal, tools, hook, recover, observer,
                Duration.ofSeconds(20), CLOCK);
        return new StepLoop(journal, model, memory, user, REGISTRY, tools.listTools(), new ExitPolicy(limits),
                new WindowBudget(100_000, 10_000), finish, execute, recover, turnOps, observer,
                SystemPrompt.load(), CLOCK);
    }

    private StepLoop loop(ScriptedUser user) {
        return loop(user, new UserConfirmHook(user), new Limits(20, 100_000, 3, 5));
    }

    private void received() {
        journal.append(new JournalEntry.TaskReceived(TASK, NOW, "добавь бежевый тренч", "cli:run", "u1",
                "core-t-42"));
    }

    private static ToolCall addItem() {
        return call("c1", "wardrobe_add_item", TRENCH);
    }

    private void journaledAddItemReply() {
        journal.append(new JournalEntry.ModelResponse(TASK, NOW, 1, new ModelReply("", List.of(addItem()),
                new Usage(10, 5, 15), "tool_calls", "fake")));
    }

    @Test
    void callBeginIsJournaledBeforeToolRuns() {
        received();
        model.thenCalls(addItem()).thenText("Добавила");
        tools.beforeEffect = () -> {
            assertThat(journal.of(JournalEntry.CallBegin.class)).singleElement()
                    .satisfies(begin -> assertThat(begin.idempotencyKey()).isEqualTo("t-42:1"));
            assertThat(journal.of(JournalEntry.CallEnd.class)).isEmpty();
        };

        loop(new ScriptedUser("1")).run(TASK);

        assertThat(tools.effects).isEqualTo(1);
        assertThat(tools.invocations.getFirst().args()).containsEntry("idempotency_key", "t-42:1");
        JournalEntry.CallBegin begin = journal.of(JournalEntry.CallBegin.class).getFirst();
        assertThat(begin.toolClass()).isEqualTo(ToolClass.WRITE_KEYED);
        assertThat(begin.arguments()).containsEntry("idempotency_key", "t-42:1").containsEntry("description", "тренч");
    }

    @Test
    void missingOrMistypedArgumentIsSkippedAsInvalid() {
        received();
        tools.listed.add(new ToolSchema("wardrobe_add_item", "", Map.of("type", "object", "properties", Map.of(
                "idempotency_key", Map.of("type", "string"), "description", Map.of("type", "string"),
                "colors", Map.of("type", "array", "items", Map.of("type", "string"))),
                "required", List.of("idempotency_key", "description", "colors"))));
        model.thenCalls(call("c1", "wardrobe_add_item", Map.of("description", "тренч")))
                .thenCalls(call("c2", "wardrobe_add_item", Map.of("description", "тренч", "colors", "BEIGE")))
                .thenCalls(addItem()).thenText("Добавила");
        ScriptedUser user = new ScriptedUser("1");

        loop(user).run(TASK);

        assertThat(journal.of(JournalEntry.CallSkipped.class)).extracting(JournalEntry.CallSkipped::reason)
                .containsExactly(SkipReason.INVALID_ARGS, SkipReason.INVALID_ARGS);
        assertThat(journal.of(JournalEntry.CallSkipped.class)).extracting(JournalEntry.CallSkipped::text)
                .containsExactly(
                        "{\"error_code\":\"CORE-TOOL-002\",\"error\":\"invalid arguments for wardrobe_add_item: "
                                + "colors is required\"}",
                        "{\"error_code\":\"CORE-TOOL-002\",\"error\":\"invalid arguments for wardrobe_add_item: "
                                + "colors must be array\"}");
        assertThat(user.asked).hasSize(1);
        assertThat(journal.of(JournalEntry.CallBegin.class)).hasSize(1);
        assertThat(tools.invocations).hasSize(1);
    }

    @Test
    void valueOutsideSchemaEnumIsSkippedWithAllowedValues() {
        received();
        tools.listed.add(new ToolSchema("wardrobe_search", "", Map.of("type", "object", "properties", Map.of(
                "excludeSeason", Map.of("type", "array", "items",
                        Map.of("type", "string", "enum", List.of("SUMMER", "WINTER")))))));
        model.thenCalls(call("c1", "wardrobe_search", Map.of("excludeSeason", List.of("UNIVERSAL"))))
                .thenText("Вот образ");

        loop(new ScriptedUser()).run(TASK);

        assertThat(journal.of(JournalEntry.CallSkipped.class)).singleElement().satisfies(skipped -> {
            assertThat(skipped.reason()).isEqualTo(SkipReason.INVALID_ARGS);
            assertThat(skipped.text()).isEqualTo("{\"error_code\":\"CORE-TOOL-002\",\"error\":\"invalid arguments "
                    + "for wardrobe_search: excludeSeason[0] must be one of: SUMMER, WINTER\"}");
        });
        assertThat(journal.of(JournalEntry.CallBegin.class)).isEmpty();
        assertThat(tools.invocations).isEmpty();
    }

    @Test
    void callEndIsJournaledAfterResult() {
        received();
        model.thenCalls(call("c1", "wardrobe_search", Map.of("season", "SUMMER"))).thenText("Вот образ");
        tools.then(new ToolOutcome.Ok("{\"items\":[]}"));

        loop(new ScriptedUser()).run(TASK);

        JournalEntry.CallEnd end = journal.of(JournalEntry.CallEnd.class).getFirst();
        assertThat(end.callNo()).isEqualTo(1);
        assertThat(end.status()).isEqualTo(CallStatus.OK);
        assertThat(end.result()).isEqualTo("{\"items\":[]}");
        assertThat(journal.entries.indexOf(journal.of(JournalEntry.CallBegin.class).getFirst()))
                .isLessThan(journal.entries.indexOf(end));
        assertThat(journal.of(JournalEntry.ConfirmAsked.class)).isEmpty();
        assertThat(journal.of(JournalEntry.CallBegin.class).getFirst().idempotencyKey()).isNull();
        assertThat(observer.events).contains(new CoreEvent.ToolCalled(TASK, 1, "wardrobe_search", CallStatus.OK));
    }

    @Test
    void modelSeesRegisteredToolsWithoutKeyParam() {
        received();
        tools.listed.add(new ToolSchema("wardrobe_add_item", "Добавить вещь", Map.of("type", "object",
                "properties", Map.of("idempotency_key", Map.of("type", "string"),
                        "description", Map.of("type", "string")),
                "required", List.of("idempotency_key", "description"))));
        tools.listed.add(new ToolSchema("wardrobe_delete", "Удалить", Map.of()));
        model.thenText("итог");

        loop(new ScriptedUser()).run(TASK);

        List<ToolSchema> seen = model.requests.getFirst().tools();
        assertThat(seen).extracting(ToolSchema::name).containsExactly("wardrobe_add_item", "ask_user");
        assertThat(((Map<?, ?>) seen.getFirst().parameters().get("properties")).keySet().stream().map(Object::toString).toList()).containsOnly("description");
    }

    @Test
    void failedAndUnknownOutcomesAreJournaledAsErrorAndUnknown() {
        received();
        model.thenCalls(call("c1", "wardrobe_search", Map.of()))
                .thenCalls(call("c2", "wardrobe_search", Map.of()))
                .thenText("итог");
        tools.then(new ToolOutcome.Failed("WRD-VAL-003", "{\"code\":\"WRD-VAL-003\"}"))
                .then(new ToolOutcome.Unknown("timeout")).then(new ToolOutcome.Unknown("timeout"));

        loop(new ScriptedUser()).run(TASK);

        assertThat(journal.of(JournalEntry.CallEnd.class)).extracting(JournalEntry.CallEnd::status)
                .containsExactly(CallStatus.ERROR, CallStatus.UNKNOWN);
        assertThat(journal.of(JournalEntry.CallEnd.class).getFirst().errorCode()).isEqualTo("WRD-VAL-003");
        assertThat(journal.of(JournalEntry.CallEnd.class).get(1).errorCode()).isEqualTo("CORE-TOOL-003");
    }

    @Test
    void refusalDoesNotCallTool() {
        received();
        model.thenCalls(addItem()).thenText("Не добавляю");

        loop(new ScriptedUser("2")).run(TASK);

        assertThat(tools.invocations).isEmpty();
        assertThat(journal.of(JournalEntry.CallBegin.class)).isEmpty();
        assertThat(journal.of(JournalEntry.ConfirmAnswered.class).getFirst().answer())
                .isEqualTo(new ConfirmationAnswer.No());
        assertThat(journal.of(JournalEntry.CallSkipped.class).getFirst().reason()).isEqualTo(SkipReason.REFUSED);
        assertThat(toolMessages(1)).containsExactly("{\"status\":\"not_executed\",\"reason\":\"user_refused\"}");
    }

    @Test
    void editDoesNotCallToolAndReachesModel() {
        received();
        model.thenCalls(addItem()).thenText("Исправила");

        loop(new ScriptedUser("цвет \"песочный\"")).run(TASK);

        assertThat(tools.invocations).isEmpty();
        assertThat(journal.of(JournalEntry.CallSkipped.class).getFirst().reason()).isEqualTo(SkipReason.EDITED);
        assertThat(toolMessages(1)).containsExactly(
                "{\"status\":\"not_executed\",\"reason\":\"user_edit\",\"user_text\":\"цвет \\\"песочный\\\"\"}");
    }

    @Test
    void emptyConfirmationIsAskedAgain() {
        received();
        model.thenCalls(addItem()).thenText("Добавила");
        ScriptedUser user = new ScriptedUser("", " ", "1");

        loop(user).run(TASK);

        assertThat(user.asked).hasSize(3).allSatisfy(prompt -> assertThat(prompt)
                .startsWith("Выполнить wardrobe_add_item:").contains("description: тренч"));
        assertThat(journal.of(JournalEntry.ConfirmAsked.class)).hasSize(1);
        assertThat(journal.of(JournalEntry.ConfirmAnswered.class)).hasSize(1);
        assertThat(tools.effects).isEqualTo(1);
    }

    @Test
    void recordedYesIsReusedAfterCrash() {
        received();
        journaledAddItemReply();
        journal.append(new JournalEntry.ConfirmAsked(TASK, NOW, "c1", "wardrobe_add_item", "Выполнить …"));
        journal.append(new JournalEntry.ConfirmAnswered(TASK, NOW, "c1", "1", new ConfirmationAnswer.Yes(), false));
        model.thenText("Добавила");
        ScriptedUser user = new ScriptedUser();

        loop(user).run(TASK);

        assertThat(user.asked).isEmpty();
        assertThat(journal.of(JournalEntry.ConfirmAsked.class)).hasSize(1);
        assertThat(tools.effects).isEqualTo(1);
        assertThat(journal.of(JournalEntry.CallEnd.class)).hasSize(1);
    }

    @Test
    void recordedNoAndEditAreReusedAfterCrash() {
        crashedAfterAnswer("2", new ConfirmationAnswer.No());
        model.thenText("Не добавляю");
        ScriptedUser user = new ScriptedUser();

        loop(user).run(TASK);

        assertThat(user.asked).isEmpty();
        assertThat(journal.of(JournalEntry.ConfirmAsked.class)).hasSize(1);
        assertThat(journal.of(JournalEntry.CallSkipped.class)).singleElement()
                .satisfies(skipped -> assertThat(skipped.reason()).isEqualTo(SkipReason.REFUSED));
        assertThat(toolMessages(0)).containsExactly("{\"status\":\"not_executed\",\"reason\":\"user_refused\"}");

        journal.entries.clear();
        crashedAfterAnswer("цвет песочный", new ConfirmationAnswer.Edit("цвет песочный"));
        model.thenText("Исправила");

        loop(user).run(TASK);

        assertThat(user.asked).isEmpty();
        assertThat(journal.of(JournalEntry.ConfirmAsked.class)).hasSize(1);
        assertThat(journal.of(JournalEntry.CallSkipped.class)).singleElement()
                .satisfies(skipped -> assertThat(skipped.reason()).isEqualTo(SkipReason.EDITED));
        assertThat(toolMessages(1)).containsExactly(
                "{\"status\":\"not_executed\",\"reason\":\"user_edit\",\"user_text\":\"цвет песочный\"}");
        assertThat(tools.invocations).isEmpty();
        assertThat(journal.of(JournalEntry.RunDone.class)).hasSize(1);
    }

    /** Журнал после падения между {@code confirm_answered} и {@code call_skipped}. */
    private void crashedAfterAnswer(String text, ConfirmationAnswer answer) {
        received();
        journaledAddItemReply();
        journal.append(new JournalEntry.ConfirmAsked(TASK, NOW, "c1", "wardrobe_add_item", "Выполнить …"));
        journal.append(new JournalEntry.ConfirmAnswered(TASK, NOW, "c1", text, answer, false));
    }

    @Test
    void unansweredConfirmationIsAskedAgain() {
        received();
        journaledAddItemReply();
        journal.append(new JournalEntry.ConfirmAsked(TASK, NOW, "c1", "wardrobe_add_item", "Добавить: тренч?"));
        model.thenText("Добавила");
        ScriptedUser user = new ScriptedUser("1");

        loop(user).run(TASK);

        assertThat(user.asked).containsExactly("Добавить: тренч?");
        assertThat(journal.of(JournalEntry.ConfirmAsked.class)).hasSize(1);
        assertThat(journal.of(JournalEntry.ConfirmAnswered.class)).hasSize(1);
        assertThat(tools.effects).isEqualTo(1);
        assertThat(model.calls()).isEqualTo(1);
    }

    @Test
    void autoConfirmDoesNotResetModelCalls() {
        received();
        model.thenCalls(addItem());
        ScriptedUser user = new ScriptedUser();

        StepLoop.Outcome outcome = loop(user, new AutoConfirmHook(), new Limits(1, 100_000, 3, 5)).run(TASK);

        assertThat(journal.of(JournalEntry.ConfirmAnswered.class).getFirst().auto()).isTrue();
        assertThat(tools.effects).isEqualTo(1);
        assertThat(user.asked).isEmpty();
        assertThat(outcome).isEqualTo(new StepLoop.Outcome.Finished(ExitReason.MAX_TURNS));
        assertThat(model.calls()).isEqualTo(1);
    }

    @Test
    void manualYesResetsModelCalls() {
        received();
        model.thenCalls(addItem()).thenText("Добавила");

        StepLoop.Outcome outcome = loop(new ScriptedUser("1"), new UserConfirmHook(new ScriptedUser("1")),
                new Limits(1, 100_000, 3, 5)).run(TASK);

        assertThat(outcome).isEqualTo(new StepLoop.Outcome.Finished(ExitReason.DONE));
        assertThat(model.calls()).isEqualTo(2);
    }

    private List<String> toolMessages(int request) {
        return model.requests.get(request).window().messages().stream()
                .filter(Window.Message.Tool.class::isInstance).map(Window.Message.Tool.class::cast)
                .map(Window.Message.Tool::text).toList();
    }
}
