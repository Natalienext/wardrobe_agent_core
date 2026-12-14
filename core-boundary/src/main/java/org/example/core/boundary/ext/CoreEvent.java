package org.example.core.boundary.ext;

import org.example.core.domain.TaskId;
import org.example.core.domain.Usage;
import org.example.core.domain.exit.ExitReason;
import org.example.core.domain.journal.JournalEntry.CallStatus;

/** События для observer (П-12); у всех — задача. */
public sealed interface CoreEvent {

    TaskId taskId();

    record ModelCalled(TaskId taskId, int step, Usage usage, String finishReason) implements CoreEvent {
    }

    record ToolCalled(TaskId taskId, int callNo, String tool, CallStatus status) implements CoreEvent {
    }

    /** Память не ответила или ход потерян; задача идёт дальше (AC-13). {@code op} — {@code recall}, {@code open_turn}… */
    record MemoryFailed(TaskId taskId, String op, String code, String reason, long elapsedMs) implements CoreEvent {
    }

    /** Исход необратимого вызова неизвестен: записан {@code waiting_human}. */
    record WaitingHuman(TaskId taskId, int callNo) implements CoreEvent {
    }

    record TaskStopped(TaskId taskId, String reason) implements CoreEvent {
    }

    record TaskFinished(TaskId taskId, ExitReason reason) implements CoreEvent {
    }
}
