package org.example.core.boundary.usecase;

import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.example.core.boundary.ext.CoreEvent;
import org.example.core.boundary.ext.CoreObserver;
import org.example.core.boundary.port.JournalPort;
import org.example.core.boundary.port.UserPort;
import org.example.core.domain.ModelReply;
import org.example.core.domain.TaskId;
import org.example.core.domain.TaskState;
import org.example.core.domain.exit.ExitActions;
import org.example.core.domain.exit.ExitReason;
import org.example.core.domain.journal.JournalEntry;

/** Конец задачи: {@code run_done} с причиной от {@code ExitPolicy}, сообщение пользователю, затем ходы памяти. */
public class FinishTask {

    private final JournalPort journal;
    private final UserPort user;
    private final TurnOps turnOps;
    private final CoreObserver observer;
    private final Clock clock;

    public FinishTask(JournalPort journal, UserPort user, TurnOps turnOps, CoreObserver observer, Clock clock) {
        this.journal = journal;
        this.user = user;
        this.turnOps = turnOps;
        this.observer = observer;
        this.clock = clock;
    }

    public void finish(TaskState state, ExitReason reason) {
        TaskId taskId = state.entries().getFirst().taskId();
        String finalText = reason == ExitReason.DONE ? state.lastReply().map(ModelReply::text).orElse("") : "";
        List<Integer> done = reason == ExitReason.PARKED ? doneCalls(state) : List.of();
        List<Integer> uncertain = reason == ExitReason.PARKED ? uncertainCalls(state) : List.of();
        journal.append(new JournalEntry.RunDone(taskId, clock.instant(), reason, finalText, done, uncertain));
        user.show(message(state, reason, finalText));
        Observers.notify(observer, new CoreEvent.TaskFinished(taskId, reason));
        turnOps.run(taskId);
    }

    /** Для {@code parked}: вызовы с {@code call_end(ok)}. */
    private static List<Integer> doneCalls(TaskState state) {
        return state.entries().stream().filter(JournalEntry.CallEnd.class::isInstance)
                .map(JournalEntry.CallEnd.class::cast).filter(end -> end.status() == JournalEntry.CallStatus.OK)
                .map(JournalEntry.CallEnd::callNo).sorted().toList();
    }

    /** Для {@code parked}: под вопросом — {@code call_begin} без {@code call_end} и {@code call_end(unknown)}. */
    private static List<Integer> uncertainCalls(TaskState state) {
        Set<Integer> ended = new HashSet<>();
        Set<Integer> uncertain = new TreeSet<>();
        for (JournalEntry entry : state.entries()) {
            if (entry instanceof JournalEntry.CallEnd end) {
                ended.add(end.callNo());
                if (end.status() == JournalEntry.CallStatus.UNKNOWN) {
                    uncertain.add(end.callNo());
                }
            }
        }
        state.entries().stream().filter(JournalEntry.CallBegin.class::isInstance)
                .map(JournalEntry.CallBegin.class::cast).filter(begin -> !ended.contains(begin.callNo()))
                .forEach(begin -> uncertain.add(begin.callNo()));
        return List.copyOf(uncertain);
    }

    private static String message(TaskState state, ExitReason reason, String finalText) {
        String template = ExitActions.of(reason).message();
        return switch (reason) {
            case DONE -> template.formatted(finalText);
            case MAX_TURNS -> template.formatted(state.counters().modelCalls());
            case ERRORS_IN_ROW -> template.formatted(state.counters().errorsInRow());
            case BUDGET, NEEDS_HUMAN, PARKED, AUTO_CLOSED -> template.formatted(state.entries().getFirst().taskId());
        };
    }
}
