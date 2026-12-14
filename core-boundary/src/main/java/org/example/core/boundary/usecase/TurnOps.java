package org.example.core.boundary.usecase;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

import org.example.core.boundary.ext.CoreObserver;
import org.example.core.boundary.port.JournalPort;
import org.example.core.boundary.port.MemoryPort;
import org.example.core.domain.TaskId;
import org.example.core.domain.TaskState;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.TurnKind;
import org.example.core.domain.memory.TurnClose;
import org.example.core.domain.memory.TurnOp;
import org.example.core.domain.memory.TurnOpen;

/**
 * Ходы памяти задачи: открытие в начале и шаги {@code TaskState.turnOps()} после {@code run_done}. Каждый шаг записан
 * отдельно: после падения или отказа Л8 следующий старт продолжит с того же места (К-2, I-15).
 */
public class TurnOps {

    private final JournalPort journal;
    private final MemoryTurns turns;
    private final TurnGuard guard;
    private final Clock clock;

    public TurnOps(JournalPort journal, MemoryPort memory, CoreObserver observer, Clock clock) {
        this.journal = journal;
        this.turns = new MemoryTurns(journal, memory, observer, clock);
        this.guard = new TurnGuard(journal, turns);
        this.clock = clock;
    }

    /** Ход задачи: {@code turn_opened} или {@code turn_open_failed} — в обоих случаях задача идёт дальше (AC-13). */
    public void openMain(TaskId taskId, String userText, boolean late) {
        open(taskId, TurnKind.MAIN, userText, late).ifPresent(failed -> journal.append(
                new JournalEntry.TurnOpenFailed(taskId, clock.instant(), TurnKind.MAIN, late, failed.code(),
                        failed.reason())));
    }

    /** Шаги законченной задачи по порядку; отказ шага 2–4 откладывает остальные до следующего старта. */
    public void run(TaskId taskId) {
        while (true) {
            List<TurnOp> ops = TaskState.from(journal.readTask(taskId)).turnOps();
            if (ops.isEmpty()) {
                return;
            }
            boolean deferred = switch (ops.getFirst()) {
                case TurnOp.LateOpenMain op -> {
                    openMain(taskId, op.userText(), true);
                    yield false;
                }
                case TurnOp.CloseMain op -> turns.close(taskId, TurnKind.MAIN, op.assistantText(), null).isPresent();
                case TurnOp.OpenReplies op -> open(taskId, TurnKind.REPLIES, op.userText(), false).isPresent();
                case TurnOp.CloseReplies op ->
                    turns.close(taskId, TurnKind.REPLIES, op.assistantText(), null).isPresent();
            };
            if (deferred) {
                return;
            }
        }
    }

    private Optional<TurnOpen.Failed> open(TaskId taskId, TurnKind kind, String userText, boolean late) {
        Optional<TurnClose.Failed> blocked = guard.closeOthers(taskId);
        if (blocked.isPresent()) {
            return Optional.of(new TurnOpen.Failed(blocked.get().code(),
                    "turn of another task is not closed: " + blocked.get().reason()));
        }
        return turns.open(taskId, kind, userText, late);
    }
}
