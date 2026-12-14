package org.example.core.boundary.usecase;

import java.util.Optional;

import org.example.core.boundary.port.JournalPort;
import org.example.core.domain.TaskId;
import org.example.core.domain.TaskState;
import org.example.core.domain.journal.JournalEntry.TurnKind;
import org.example.core.domain.memory.TurnClose;

/**
 * Перед каждым {@code openTurn} закрывает открытые ходы других задач (решение 14, I-16): у пользователя Л8 один
 * открытый ход, и новый сделал бы прежний {@code abandoned} — его факты не разбираются.
 */
final class TurnGuard {

    private final JournalPort journal;
    private final MemoryTurns turns;

    TurnGuard(JournalPort journal, MemoryTurns turns) {
        this.journal = journal;
        this.turns = turns;
    }

    /** Отказ закрытия — открывать нельзя. */
    Optional<TurnClose.Failed> closeOthers(TaskId opening) {
        for (TaskId taskId : journal.taskIds()) {
            if (taskId.equals(opening)) {
                continue;
            }
            TaskState state = TaskState.from(journal.readTask(taskId));
            for (TurnKind kind : state.openTurns()) {
                String note = state.unfinishedNote().orElse(null);
                Optional<TurnClose.Failed> failed = turns.close(taskId, kind, state.turnCloseText(kind), note);
                if (failed.isPresent()) {
                    return failed;
                }
            }
        }
        return Optional.empty();
    }
}
