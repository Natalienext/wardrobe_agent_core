package org.example.core.boundary.usecase;

import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

import org.example.core.boundary.ext.BeforeCallHook;
import org.example.core.boundary.ext.CoreEvent;
import org.example.core.boundary.ext.CoreObserver;
import org.example.core.boundary.ext.HookDecision;
import org.example.core.boundary.ext.PendingCall;
import org.example.core.boundary.port.JournalPort;
import org.example.core.boundary.port.ToolOutcome;
import org.example.core.boundary.port.ToolPort;
import org.example.core.domain.CallKeys;
import org.example.core.domain.TaskId;
import org.example.core.domain.TaskState;
import org.example.core.domain.ToolCall;
import org.example.core.domain.answer.ConfirmationAnswer;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.CallStatus;
import org.example.core.domain.journal.JournalEntry.DecidedBy;
import org.example.core.domain.journal.JournalEntry.SkipReason;
import org.example.core.domain.tool.ToolSpec;

/**
 * Исполнение вызова (раздел 7 design): для {@code confirm=true} — {@code confirm_asked} → hook →
 * {@code confirm_answered}; «да» → {@code call_begin} с ключом {@link CallKeys} → {@link ToolPort#call} →
 * {@code call_end}; исход неизвестен → {@link RecoverCall}; «нет» и правка → {@code call_skipped}, инструмент не
 * вызывается.
 */
public class ExecuteCall {

    private final JournalPort journal;
    private final ToolPort tools;
    private final BeforeCallHook hook;
    private final RecoverCall recoverCall;
    private final CoreObserver observer;
    private final Duration timeout;
    private final Clock clock;

    public ExecuteCall(JournalPort journal, ToolPort tools, BeforeCallHook hook, RecoverCall recoverCall,
            CoreObserver observer, Duration timeout, Clock clock) {
        this.journal = journal;
        this.tools = tools;
        this.hook = hook;
        this.recoverCall = recoverCall;
        this.observer = observer;
        this.timeout = timeout;
        this.clock = clock;
    }

    public void execute(TaskId taskId, TaskState state, ToolCall call, ToolSpec spec, boolean confirmed) {
        if (spec.confirm() && !confirmed) {
            JournalEntry.ConfirmAsked asked = new JournalEntry.ConfirmAsked(taskId, clock.instant(), call.id(),
                    call.name(), shown(call));
            journal.append(asked);
            if (!confirm(asked)) {
                return;
            }
        }
        int callNo = (int) state.entries().stream().filter(JournalEntry.CallBegin.class::isInstance).count() + 1;
        Map<String, Object> args = new LinkedHashMap<>(call.arguments());
        String key = null;
        if (spec.keyParam() != null) {
            key = CallKeys.derive(taskId, callNo);
            args.put(spec.keyParam(), key);
        }
        JournalEntry.CallBegin begin = new JournalEntry.CallBegin(taskId, clock.instant(), callNo, call.id(),
                call.name(), spec.cls(), args, key);
        journal.append(begin);
        switch (tools.call(call.name(), args, timeout)) {
            case ToolOutcome.Ok ok -> end(begin, CallStatus.OK, ok.text(), null);
            case ToolOutcome.Failed failed -> end(begin, CallStatus.ERROR, failed.text(), failed.code());
            case ToolOutcome.Unknown unknown -> recoverCall.liveUnknown(spec, begin, unknown);
        }
    }

    /** Записанное подтверждение без ответа (AC-14): показать снова тот же текст. */
    public void askAgain(JournalEntry.ConfirmAsked asked) {
        confirm(asked);
    }

    /** Hook → {@code confirm_answered}; «нет» и правка сразу дают {@code call_skipped}. Возвращает «да». */
    private boolean confirm(JournalEntry.ConfirmAsked asked) {
        HookDecision decision = hook.before(new PendingCall(asked.taskId(), asked.toolCallId(), asked.tool(),
                asked.shown()));
        ConfirmationAnswer answer = switch (decision) {
            case HookDecision.Proceed proceed -> new ConfirmationAnswer.Yes();
            case HookDecision.Refuse refuse -> new ConfirmationAnswer.No();
            case HookDecision.Edit edit -> new ConfirmationAnswer.Edit(edit.text());
        };
        boolean auto = decision instanceof HookDecision.Proceed proceed && proceed.auto();
        journal.append(new JournalEntry.ConfirmAnswered(asked.taskId(), clock.instant(), asked.toolCallId(),
                decision.text(), answer, auto));
        if (answer instanceof ConfirmationAnswer.Yes) {
            return true;
        }
        skip(asked.taskId(), asked.toolCallId(), asked.tool(), answer);
        return false;
    }

    /**
     * Записанные «нет» или правка без {@code call_skipped} (падение между ними): {@code call_skipped} по записанному
     * ответу, без нового вопроса (решение 31).
     */
    public void skipRecorded(TaskId taskId, ToolCall call, ConfirmationAnswer answer) {
        skip(taskId, call.id(), call.name(), answer);
    }

    private void skip(TaskId taskId, String toolCallId, String tool, ConfirmationAnswer answer) {
        switch (answer) {
            case ConfirmationAnswer.Yes yes -> throw new IllegalArgumentException("yes is not a skip");
            case ConfirmationAnswer.No no -> journal.append(new JournalEntry.CallSkipped(taskId, clock.instant(),
                    toolCallId, tool, SkipReason.REFUSED,
                    "{\"status\":\"not_executed\",\"reason\":\"user_refused\"}"));
            case ConfirmationAnswer.Edit edit -> journal.append(new JournalEntry.CallSkipped(taskId, clock.instant(),
                    toolCallId, tool, SkipReason.EDITED,
                    "{\"status\":\"not_executed\",\"reason\":\"user_edit\",\"user_text\":"
                            + ToolResults.quote(edit.text()) + "}"));
        }
    }

    private void end(JournalEntry.CallBegin begin, CallStatus status, String result, String errorCode) {
        journal.append(new JournalEntry.CallEnd(begin.taskId(), clock.instant(), begin.callNo(), status, result,
                errorCode, DecidedBy.TOOL, false));
        Observers.notify(observer, new CoreEvent.ToolCalled(begin.taskId(), begin.callNo(), begin.tool(), status));
    }

    /** Точные данные вызова для подтверждения (решение 4). */
    private static String shown(ToolCall call) {
        StringBuilder text = new StringBuilder("Выполнить ").append(call.name()).append(':');
        call.arguments().forEach((name, value) -> text.append("\n  ").append(name).append(": ").append(value));
        return text.append("\n1 — да, 2 — нет, другой текст — правка").toString();
    }
}
