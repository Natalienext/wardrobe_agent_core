package org.example.core.boundary.usecase;

import java.time.Clock;
import java.util.List;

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

/** Конец задачи: {@code run_done} с причиной от {@code ExitPolicy}, затем сообщение пользователю. */
public class FinishTask {

    private final JournalPort journal;
    private final UserPort user;
    private final CoreObserver observer;
    private final Clock clock;

    public FinishTask(JournalPort journal, UserPort user, CoreObserver observer, Clock clock) {
        this.journal = journal;
        this.user = user;
        this.observer = observer;
        this.clock = clock;
    }

    public void finish(TaskState state, ExitReason reason) {
        TaskId taskId = state.entries().getFirst().taskId();
        String finalText = reason == ExitReason.DONE ? state.lastReply().map(ModelReply::text).orElse("") : "";
        journal.append(new JournalEntry.RunDone(taskId, clock.instant(), reason, finalText, List.of(), List.of()));
        user.show(message(state, reason, finalText));
        Observers.notify(observer, new CoreEvent.TaskFinished(taskId, reason));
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
