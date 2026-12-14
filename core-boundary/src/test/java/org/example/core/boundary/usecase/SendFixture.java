package org.example.core.boundary.usecase;

import static org.example.core.boundary.fake.FakeModel.call;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.example.core.boundary.ext.AutoConfirmHook;
import org.example.core.boundary.fake.FakeModel;
import org.example.core.boundary.fake.FakeToolPort;
import org.example.core.boundary.fake.FakeToolPort.Invocation;
import org.example.core.boundary.fake.InMemoryJournal;
import org.example.core.boundary.fake.RecordingObserver;
import org.example.core.boundary.fake.ScriptedUser;
import org.example.core.domain.ModelReply;
import org.example.core.domain.TaskId;
import org.example.core.domain.Usage;
import org.example.core.domain.exit.ExitPolicy;
import org.example.core.domain.exit.Limits;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.recovery.ClassRecoveryPolicy;
import org.example.core.domain.tool.ToolClass;
import org.example.core.domain.tool.ToolRegistry;
import org.example.core.domain.tool.ToolSpec;
import org.example.core.domain.window.SystemPrompt;
import org.example.core.domain.window.WindowBudget;

/** Ядро на фейках с отправкой без проверки ({@code check: none}): обрыв отправки всегда ведёт к человеку. */
final class SendFixture {

    static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");
    static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    static final TaskId OLD = new TaskId("t-41");

    final InMemoryJournal journal = new InMemoryJournal();
    final FakeModel model = new FakeModel();
    final FakeToolPort tools = new FakeToolPort();

    /** Новый запуск ядра на том же журнале. */
    StartUseCase start(ScriptedUser user) {
        RecordingObserver observer = new RecordingObserver();
        Duration timeout = Duration.ofSeconds(20);
        ToolRegistry registry = new ToolRegistry(List.of(new ToolSpec("outfit_send", ToolClass.IRREVERSIBLE,
                Optional.of("none"), true, "message_id", true)));
        ExitPolicy policy = new ExitPolicy(new Limits(20, 100_000, 3, 5));
        FinishTask finish = new FinishTask(journal, user, observer, CLOCK);
        RecoverCall recover = new RecoverCall(journal, tools, registry, new ClassRecoveryPolicy(), observer, timeout,
                CLOCK);
        ExecuteCall execute = new ExecuteCall(journal, tools, new AutoConfirmHook(), recover, observer, timeout,
                CLOCK);
        StepLoop loop = new StepLoop(journal, model, user, registry, List.of(), policy,
                new WindowBudget(100_000, 10_000), finish, execute, recover, observer, SystemPrompt.load(), CLOCK);
        return new StartUseCase(journal, loop, finish, policy, user, "u1", CLOCK);
    }

    AnswerUseCase answers() {
        return new AnswerUseCase(journal, CLOCK);
    }

    /** Журнал задачи {@link #OLD} после падения внутри отправки. */
    SendFixture crashedInsideSend() {
        journal.append(new JournalEntry.TaskReceived(OLD, NOW, "отправь образ", "cli:run", "u1", "core-t-41"));
        journal.append(new JournalEntry.ModelResponse(OLD, NOW, 1, new ModelReply("",
                List.of(call("c1", "outfit_send", Map.of("text", "тренч и джинсы"))), new Usage(10, 5, 15),
                "tool_calls", "fake")));
        journal.append(new JournalEntry.CallBegin(OLD, NOW, 1, "c1", "outfit_send", ToolClass.IRREVERSIBLE,
                Map.of("text", "тренч и джинсы", "message_id", "t-41:1"), "t-41:1"));
        return this;
    }

    /** То же, и ядро уже записало {@code waiting_human}. */
    SendFixture waiting() {
        crashedInsideSend();
        journal.append(new JournalEntry.WaitingHuman(OLD, NOW, 1, "outfit_send", "t-41:1", "none",
                "тренч и джинсы"));
        return this;
    }

    static Invocation resend() {
        return new Invocation("outfit_send", Map.of("text", "тренч и джинсы", "message_id", "t-41:1"));
    }

    <T extends JournalEntry> T only(Class<T> type) {
        List<T> found = journal.of(type);
        if (found.size() != 1) {
            throw new AssertionError("expected one " + type.getSimpleName() + ", got " + found);
        }
        return found.getFirst();
    }
}
