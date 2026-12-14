package org.example.core.boundary.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.example.core.boundary.fake.FakeModel.call;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.example.core.boundary.ext.AutoConfirmHook;
import org.example.core.boundary.ext.CoreEvent;
import org.example.core.boundary.fake.FakeMemory;
import org.example.core.boundary.fake.FakeModel;
import org.example.core.boundary.fake.FakeToolPort;
import org.example.core.boundary.fake.FakeToolPort.Invocation;
import org.example.core.boundary.fake.InMemoryJournal;
import org.example.core.boundary.fake.RecordingObserver;
import org.example.core.boundary.fake.ScriptedUser;
import org.example.core.boundary.port.ToolOutcome;
import org.example.core.domain.ModelReply;
import org.example.core.domain.TaskId;
import org.example.core.domain.TaskState;
import org.example.core.domain.Usage;
import org.example.core.domain.exit.ExitPolicy;
import org.example.core.domain.exit.ExitReason;
import org.example.core.domain.exit.Limits;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.CallStatus;
import org.example.core.domain.journal.JournalEntry.DecidedBy;
import org.example.core.domain.recovery.ClassRecoveryPolicy;
import org.example.core.domain.tool.ToolClass;
import org.example.core.domain.tool.ToolRegistry;
import org.example.core.domain.tool.ToolSpec;
import org.example.core.domain.window.SystemPrompt;
import org.example.core.domain.window.WindowBudget;
import org.junit.jupiter.api.Test;

class RecoverCallTest {

    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final TaskId TASK = new TaskId("t-42");
    /** Ключ, который нельзя вывести заново: повтор обязан взять его из {@code call_begin}. */
    private static final String JOURNALED_KEY = "t-42:журнал";
    private static final String SENT = "{\"message_id\":\"x\",\"status\":\"sent\",\"attempts\":1}";
    private static final String NOT_SENT = "{\"message_id\":\"x\",\"status\":\"not_sent\",\"attempts\":0}";
    private static final String UNKNOWN = "{\"message_id\":\"x\",\"status\":\"unknown\",\"attempts\":1}";

    private final InMemoryJournal journal = new InMemoryJournal();
    private final FakeModel model = new FakeModel();
    private final FakeMemory memory = new FakeMemory();
    private final FakeToolPort tools = new FakeToolPort();
    private final RecordingObserver observer = new RecordingObserver();

    private static ToolRegistry registry(String check) {
        return new ToolRegistry(List.of(
                new ToolSpec("wardrobe_search", ToolClass.READ, Optional.empty(), false, null, true),
                new ToolSpec("wardrobe_add_item", ToolClass.WRITE_KEYED, Optional.empty(), true, "idempotency_key",
                        true),
                new ToolSpec("outfit_send", ToolClass.IRREVERSIBLE, Optional.of(check), true, "message_id", true),
                new ToolSpec("outfit_send_check", ToolClass.CHECK, Optional.empty(), false, null, false)));
    }

    private StepLoop.Outcome run(String check, Limits limits) {
        ScriptedUser user = new ScriptedUser(false);
        ToolRegistry registry = registry(check);
        Duration timeout = Duration.ofSeconds(20);
        TurnOps turnOps = new TurnOps(journal, memory, observer, CLOCK);
        RecoverCall recover = new RecoverCall(journal, tools, registry, new ClassRecoveryPolicy(), observer, timeout,
                CLOCK);
        ExecuteCall execute = new ExecuteCall(journal, tools, new AutoConfirmHook(), recover, observer, timeout,
                CLOCK);
        return new StepLoop(journal, model, memory, user, registry, List.of(), new ExitPolicy(limits),
                new WindowBudget(100_000, 10_000), new FinishTask(journal, user, turnOps, observer, CLOCK), execute, recover,
                turnOps, observer, SystemPrompt.load(), CLOCK).run(TASK);
    }

    private StepLoop.Outcome run() {
        return run("outfit_send_check", new Limits(20, 100_000, 3, 5));
    }

    private void received() {
        journal.append(new JournalEntry.TaskReceived(TASK, NOW, "задача", "cli:run", "u1", "core-t-42"));
    }

    /** Журнал после падения между {@code call_begin} и {@code call_end}. */
    private void crashedInside(String tool, ToolClass cls, Map<String, Object> args, String keyParam) {
        received();
        journal.append(new JournalEntry.ModelResponse(TASK, NOW, 1, new ModelReply("",
                List.of(call("c1", tool, args)), new Usage(10, 5, 15), "tool_calls", "fake")));
        Map<String, Object> withKey = new LinkedHashMap<>(args);
        if (keyParam != null) {
            withKey.put(keyParam, JOURNALED_KEY);
        }
        journal.append(new JournalEntry.CallBegin(TASK, NOW, 1, "c1", tool, cls, withKey,
                keyParam == null ? null : JOURNALED_KEY));
    }

    private void crashedInsideSend() {
        crashedInside("outfit_send", ToolClass.IRREVERSIBLE, Map.of("text", "образ"), "message_id");
    }

    private JournalEntry.CallEnd onlyEnd() {
        assertThat(journal.of(JournalEntry.CallBegin.class)).hasSize(1);
        assertThat(journal.of(JournalEntry.CallEnd.class)).hasSize(1);
        return journal.of(JournalEntry.CallEnd.class).getFirst();
    }

    private static Invocation send(String id) {
        return new Invocation("outfit_send", Map.of("text", "образ", "message_id", id));
    }

    private static Invocation check(String id) {
        return new Invocation("outfit_send_check", Map.of("message_id", id));
    }

    @Test
    void readIsRetriedAfterCrashWithoutCallEnd() {
        crashedInside("wardrobe_search", ToolClass.READ, Map.of("excludeSeason", "WINTER"), null);
        tools.then(new ToolOutcome.Ok("{\"items\":[]}"));
        model.thenText("итог");

        run();

        assertThat(tools.invocations)
                .containsExactly(new Invocation("wardrobe_search", Map.of("excludeSeason", "WINTER")));
        assertThat(onlyEnd()).isEqualTo(new JournalEntry.CallEnd(TASK, NOW, 1, CallStatus.OK, "{\"items\":[]}", null,
                DecidedBy.TOOL, true));
        assertThat(model.calls()).isEqualTo(1);
    }

    @Test
    void writeKeyedIsRetriedWithKeyFromCallBegin() {
        crashedInside("wardrobe_add_item", ToolClass.WRITE_KEYED, Map.of("description", "тренч"), "idempotency_key");
        model.thenText("итог");

        run();

        assertThat(tools.invocations).containsExactly(new Invocation("wardrobe_add_item",
                Map.of("description", "тренч", "idempotency_key", JOURNALED_KEY)));
        assertThat(onlyEnd().status()).isEqualTo(CallStatus.OK);
        assertThat(journal.of(JournalEntry.ConfirmAsked.class)).isEmpty();
    }

    @Test
    void toolTimeoutIsRetriedWithSameCallNoAndKey() {
        received();
        model.thenCalls(call("c1", "wardrobe_add_item", Map.of("description", "тренч"))).thenText("итог");
        tools.then(new ToolOutcome.Unknown("timeout"));

        run();

        assertThat(tools.invocations).hasSize(2)
                .allSatisfy(invocation -> assertThat(invocation.args()).containsEntry("idempotency_key", "t-42:1"));
        assertThat(onlyEnd().status()).isEqualTo(CallStatus.OK);
        assertThat(onlyEnd().callNo()).isEqualTo(1);
        assertThat(onlyEnd().retried()).isTrue();
    }

    @Test
    void secondTimeoutClosesCallAsUnknown() {
        received();
        model.thenCalls(call("c1", "wardrobe_add_item", Map.of("description", "тренч"))).thenText("итог");
        tools.then(new ToolOutcome.Unknown("timeout")).then(new ToolOutcome.Unknown("timeout"));

        run();

        assertThat(tools.invocations).hasSize(2);
        assertThat(onlyEnd().status()).isEqualTo(CallStatus.UNKNOWN);
        assertThat(onlyEnd().errorCode()).isEqualTo("CORE-TOOL-003");
        assertThat(onlyEnd().result()).isEqualTo("{\"error_code\":\"CORE-TOOL-003\","
                + "\"error\":\"tool wardrobe_add_item timed out, outcome unknown\"}");
    }

    @Test
    void deadServerCountsAsErrorInRow() {
        received();
        model.thenCalls(call("c1", "wardrobe_search", Map.of()));
        tools.then(new ToolOutcome.Unknown("CORE-MCP-002")).then(new ToolOutcome.Unknown("CORE-MCP-002"));

        StepLoop.Outcome outcome = run("outfit_send_check", new Limits(20, 100_000, 1, 5));

        assertThat(onlyEnd().errorCode()).isEqualTo("CORE-MCP-002");
        assertThat(onlyEnd().result()).isEqualTo("{\"error_code\":\"CORE-MCP-002\",\"error\":\"MCP server exited\"}");
        assertThat(outcome).isEqualTo(new StepLoop.Outcome.Finished(ExitReason.ERRORS_IN_ROW));
        assertThat(model.calls()).isEqualTo(1);
    }

    @Test
    void irreversibleIsCheckedBeforeRetry() {
        crashedInsideSend();
        tools.then(new ToolOutcome.Ok(SENT));
        model.thenText("итог");

        run();

        assertThat(tools.invocations).containsExactly(check(JOURNALED_KEY));
        assertThat(onlyEnd()).isEqualTo(new JournalEntry.CallEnd(TASK, NOW, 1, CallStatus.OK, SENT, null,
                DecidedBy.CHECK, false));
    }

    @Test
    void checkNotSentRetriesWithSameMessageId() {
        crashedInsideSend();
        tools.then(new ToolOutcome.Ok(NOT_SENT)).then(new ToolOutcome.Ok("{\"status\":\"sent\"}"));
        model.thenText("итог");

        run();

        assertThat(tools.invocations).containsExactly(check(JOURNALED_KEY), send(JOURNALED_KEY));
        assertThat(onlyEnd().status()).isEqualTo(CallStatus.OK);
        assertThat(onlyEnd().decidedBy()).isEqualTo(DecidedBy.TOOL);
        assertThat(onlyEnd().retried()).isTrue();
    }

    @Test
    void liveSendTimeoutIsCheckedNotRepeated() {
        received();
        model.thenCalls(call("c1", "outfit_send", Map.of("text", "образ"))).thenText("итог");
        tools.then(new ToolOutcome.Unknown("timeout")).then(new ToolOutcome.Ok(SENT));

        run();

        assertThat(tools.invocations).containsExactly(send("t-42:1"), check("t-42:1"));
        assertThat(onlyEnd().decidedBy()).isEqualTo(DecidedBy.CHECK);
    }

    @Test
    void sendIsRepeatedAtMostOnceWhenCheckSaysNotSent() {
        crashedInsideSend();
        tools.then(new ToolOutcome.Ok(NOT_SENT)).then(new ToolOutcome.Unknown("timeout"))
                .then(new ToolOutcome.Ok(NOT_SENT));
        model.thenText("итог");

        run();

        assertThat(tools.invocations).containsExactly(check(JOURNALED_KEY), send(JOURNALED_KEY), check(JOURNALED_KEY));
        assertThat(onlyEnd().status()).isEqualTo(CallStatus.UNKNOWN);
    }

    @Test
    void irreversibleWithoutCheckWaitsForHuman() {
        crashedInsideSend();

        StepLoop.Outcome outcome = run("none", new Limits(20, 100_000, 3, 5));

        assertWaits(outcome, "none");
        assertThat(tools.invocations).isEmpty();
    }

    @Test
    void checkUnknownWaitsForHuman() {
        crashedInsideSend();
        tools.then(new ToolOutcome.Ok(UNKNOWN));

        assertWaits(run(), "unknown");
        assertThat(tools.invocations).containsExactly(check(JOURNALED_KEY));
    }

    @Test
    void failedCheckWaitsForHuman() {
        crashedInsideSend();
        tools.then(new ToolOutcome.Unknown("CORE-MCP-002"));

        assertWaits(run(), "unknown");
        assertThat(tools.invocations).containsExactly(check(JOURNALED_KEY));
    }

    private void assertWaits(StepLoop.Outcome outcome, String check) {
        assertThat(outcome).isEqualTo(new StepLoop.Outcome.Finished(ExitReason.NEEDS_HUMAN));
        assertThat(journal.of(JournalEntry.WaitingHuman.class)).containsExactly(
                new JournalEntry.WaitingHuman(TASK, NOW, 1, "outfit_send", JOURNALED_KEY, check, "образ"));
        assertThat(journal.of(JournalEntry.CallEnd.class)).isEmpty();
        assertThat(journal.of(JournalEntry.RunDone.class)).isEmpty();
        assertThat(TaskState.from(journal.entries).openCall()).isPresent();
        assertThat(observer.events).containsExactly(new CoreEvent.WaitingHuman(TASK, 1));
        assertThat(model.calls()).isZero();
    }

    @Test
    void toolGoneFromRegistryIsNotRun() {
        crashedInside("wardrobe_delete", ToolClass.IRREVERSIBLE, Map.of(), "message_id");
        model.thenText("итог");

        run();

        assertThat(tools.invocations).isEmpty();
        assertThat(onlyEnd().status()).isEqualTo(CallStatus.UNKNOWN);
        assertThat(onlyEnd().errorCode()).isEqualTo("CORE-TOOL-001");
    }
}
