package org.example.core.boundary.usecase;

import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.example.core.boundary.ext.CoreEvent;
import org.example.core.boundary.ext.CoreObserver;
import org.example.core.boundary.port.JournalPort;
import org.example.core.boundary.port.ToolOutcome;
import org.example.core.boundary.port.ToolPort;
import org.example.core.domain.answer.HumanAnswer;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.CallBegin;
import org.example.core.domain.journal.JournalEntry.CallStatus;
import org.example.core.domain.journal.JournalEntry.DecidedBy;
import org.example.core.domain.recovery.CheckStatus;
import org.example.core.domain.recovery.RecoveryDecision;
import org.example.core.domain.recovery.RecoveryPolicy;
import org.example.core.domain.tool.ToolRegistry;
import org.example.core.domain.tool.ToolSpec;

/**
 * Вызов без ясного исхода (раздел 6 design): открытый {@code call_begin} после рестарта или {@code Unknown} в живом
 * процессе. Решает {@link RecoveryPolicy}; повтор закрывается {@code call_end} того же вызова, второго
 * {@code call_begin} и нового ключа нет. Если узнать исход нечем — {@code waiting_human}, вызов остаётся открытым.
 */
public class RecoverCall {

    private static final String SERVER_EXITED = "CORE-MCP-002";

    private final JournalPort journal;
    private final ToolPort tools;
    private final ToolRegistry registry;
    private final RecoveryPolicy policy;
    private final CoreObserver observer;
    private final Duration timeout;
    private final Clock clock;

    public RecoverCall(JournalPort journal, ToolPort tools, ToolRegistry registry, RecoveryPolicy policy,
            CoreObserver observer, Duration timeout, Clock clock) {
        this.journal = journal;
        this.tools = tools;
        this.registry = registry;
        this.policy = policy;
        this.observer = observer;
        this.timeout = timeout;
        this.clock = clock;
    }

    /** После рестарта: {@code call_begin} без {@code call_end}. */
    public void recover(CallBegin begin, Optional<HumanAnswer> answer) {
        Optional<ToolSpec> spec = registry.lookupForModel(begin.tool());
        if (spec.isEmpty()) {
            end(begin, CallStatus.UNKNOWN, ToolResults.error("CORE-TOOL-001", "unknown tool " + begin.tool()),
                    "CORE-TOOL-001", DecidedBy.TOOL, false);
            return;
        }
        resolve(spec.get(), begin, policy.decide(spec.get(), begin, answer), "");
    }

    /** {@code Unknown} первого исполнения в живом процессе. */
    void liveUnknown(ToolSpec spec, CallBegin begin, ToolOutcome.Unknown unknown) {
        resolve(spec, begin, policy.onLiveUnknown(spec, begin, 0), unknown.reason());
    }

    private void resolve(ToolSpec spec, CallBegin begin, RecoveryDecision first, String firstReason) {
        RecoveryDecision decision = first;
        String reason = firstReason;
        DecidedBy retryBy = DecidedBy.TOOL;
        int retries = 0;
        while (true) {
            switch (decision) {
                case RecoveryDecision.Retry retry -> {
                    ToolOutcome outcome = tools.call(begin.tool(), arguments(spec, begin, retry.key()), timeout);
                    retries++;
                    switch (outcome) {
                        case ToolOutcome.Ok ok -> {
                            end(begin, CallStatus.OK, ok.text(), null, retryBy, true);
                            return;
                        }
                        case ToolOutcome.Failed failed -> {
                            end(begin, CallStatus.ERROR, failed.text(), failed.code(), retryBy, true);
                            return;
                        }
                        case ToolOutcome.Unknown unknown -> {
                            reason = unknown.reason();
                            decision = policy.onLiveUnknown(spec, begin, retries);
                        }
                    }
                }
                case RecoveryDecision.Check check -> {
                    ToolOutcome outcome = tools.call(check.checkTool(), Map.of(spec.keyParam(), check.messageId()),
                            timeout);
                    String text = outcome instanceof ToolOutcome.Ok ok ? ok.text() : "";
                    switch (CheckStatus.parse(text)) {
                        case SENT -> {
                            end(begin, CallStatus.OK, text, null, DecidedBy.CHECK, retries > 0);
                            return;
                        }
                        case NOT_SENT -> decision = retries == 0 ? new RecoveryDecision.Retry(check.messageId())
                                : new RecoveryDecision.GiveUp();
                        case UNKNOWN -> decision = new RecoveryDecision.AskHuman();
                    }
                }
                case RecoveryDecision.AskHuman ask -> {
                    waitHuman(spec, begin);
                    return;
                }
                case RecoveryDecision.ApplyHuman human -> {
                    switch (human.answer()) {
                        case SENT -> {
                            end(begin, CallStatus.OK, "interrupted; человек: дошло", null, DecidedBy.HUMAN, false);
                            return;
                        }
                        case SKIP -> {
                            end(begin, CallStatus.INTERRUPTED, "не отправлено по решению человека", null,
                                    DecidedBy.HUMAN, false);
                            return;
                        }
                        case RETRY -> {
                            retryBy = DecidedBy.HUMAN;
                            decision = new RecoveryDecision.Retry(begin.idempotencyKey());
                        }
                    }
                }
                case RecoveryDecision.GiveUp giveUp -> {
                    giveUp(begin, reason, retries > 0);
                    return;
                }
            }
        }
    }

    private void giveUp(CallBegin begin, String reason, boolean retried) {
        boolean exited = SERVER_EXITED.equals(reason);
        String code = exited ? SERVER_EXITED : "CORE-TOOL-003";
        String message = exited ? "MCP server exited" : "tool " + begin.tool() + " timed out, outcome unknown";
        end(begin, CallStatus.UNKNOWN, ToolResults.error(code, message), code, DecidedBy.TOOL, retried);
    }

    private void waitHuman(ToolSpec spec, CallBegin begin) {
        String check = ToolSpec.NO_CHECK.equals(spec.check().orElseThrow()) ? ToolSpec.NO_CHECK : "unknown";
        String messageText = begin.arguments().entrySet().stream()
                .filter(argument -> !argument.getKey().equals(spec.keyParam()))
                .map(argument -> String.valueOf(argument.getValue())).collect(Collectors.joining("\n"));
        journal.append(new JournalEntry.WaitingHuman(begin.taskId(), clock.instant(), begin.callNo(), begin.tool(),
                begin.idempotencyKey(), check, messageText));
        Observers.notify(observer, new CoreEvent.WaitingHuman(begin.taskId(), begin.callNo()));
    }

    private static Map<String, Object> arguments(ToolSpec spec, CallBegin begin, String key) {
        Map<String, Object> arguments = new LinkedHashMap<>(begin.arguments());
        if (spec.keyParam() != null) {
            arguments.put(spec.keyParam(), key);
        }
        return arguments;
    }

    private void end(CallBegin begin, CallStatus status, String result, String errorCode, DecidedBy decidedBy,
            boolean retried) {
        journal.append(new JournalEntry.CallEnd(begin.taskId(), clock.instant(), begin.callNo(), status, result,
                errorCode, decidedBy, retried));
        Observers.notify(observer, new CoreEvent.ToolCalled(begin.taskId(), begin.callNo(), begin.tool(), status));
    }
}
