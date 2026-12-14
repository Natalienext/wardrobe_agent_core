package org.example.core.boundary.usecase;

import java.time.Clock;
import java.util.Optional;

import org.example.core.boundary.ext.CoreEvent;
import org.example.core.boundary.ext.CoreObserver;
import org.example.core.boundary.port.JournalPort;
import org.example.core.boundary.port.MemoryPort;
import org.example.core.domain.TaskId;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.TurnKind;
import org.example.core.domain.journal.JournalEntry.TurnOutcome;
import org.example.core.domain.memory.TurnClose;
import org.example.core.domain.memory.TurnOpen;

/** Один запрос к памяти о ходе задачи и его запись в журнал; отказ — событие observer. */
final class MemoryTurns {

    private final JournalPort journal;
    private final MemoryPort memory;
    private final CoreObserver observer;
    private final Clock clock;

    MemoryTurns(JournalPort journal, MemoryPort memory, CoreObserver observer, Clock clock) {
        this.journal = journal;
        this.memory = memory;
        this.observer = observer;
        this.clock = clock;
    }

    /** {@code turn_opened}; при отказе записи нет — её решает вызывающий. */
    Optional<TurnOpen.Failed> open(TaskId taskId, TurnKind kind, String userText, boolean late) {
        String externalId = externalId(taskId, kind);
        long started = clock.millis();
        switch (memory.openTurn(externalId, userText)) {
            case TurnOpen.Opened opened -> journal.append(new JournalEntry.TurnOpened(taskId, clock.instant(), kind,
                    externalId, opened.turnId(), false, late));
            case TurnOpen.AlreadyExists exists -> journal.append(new JournalEntry.TurnOpened(taskId, clock.instant(),
                    kind, externalId, null, true, late));
            case TurnOpen.Failed failed -> {
                failed(taskId, "open_turn", failed.code(), failed.reason(), started);
                return Optional.of(failed);
            }
        }
        return Optional.empty();
    }

    /** {@code turn_closed} на любой окончательный ответ; при отказе записи нет: повтор при следующем старте. */
    Optional<TurnClose.Failed> close(TaskId taskId, TurnKind kind, String assistantText, String note) {
        String externalId = externalId(taskId, kind);
        long started = clock.millis();
        TurnClose reply = memory.closeTurn(externalId, assistantText);
        if (reply instanceof TurnClose.Failed failed) {
            failed(taskId, "close_turn", failed.code(), failed.reason(), started);
            return Optional.of(failed);
        }
        TurnOutcome outcome = switch (reply) {
            case TurnClose.Closed closed -> TurnOutcome.CLOSED;
            case TurnClose.NotOpen notOpen when "abandoned".equals(notOpen.status()) -> {
                failed(taskId, "close_turn", "CORE-MEM-004", "memory turn " + externalId + " was abandoned", started);
                yield TurnOutcome.ABANDONED;
            }
            case TurnClose.NotOpen notOpen -> TurnOutcome.ALREADY_CLOSED;
            case TurnClose.NotFound notFound -> TurnOutcome.NOT_FOUND;
            case TurnClose.Foreign foreign -> {
                failed(taskId, "close_turn", "CORE-MEM-003",
                        "memory turn " + externalId + " belongs to another user", started);
                yield TurnOutcome.FOREIGN;
            }
            case TurnClose.Failed failed -> throw new IllegalStateException("handled above");
        };
        journal.append(new JournalEntry.TurnClosed(taskId, clock.instant(), kind, outcome, note));
        return Optional.empty();
    }

    private void failed(TaskId taskId, String op, String code, String reason, long started) {
        Observers.notify(observer, new CoreEvent.MemoryFailed(taskId, op, code, reason, clock.millis() - started));
    }

    /** {@code <journal_id>:<task_id>}; у хода с репликами — свой id: {@code external_id} в памяти уникален. */
    private String externalId(TaskId taskId, TurnKind kind) {
        String main = journal.journalId() + ":" + taskId;
        return switch (kind) {
            case MAIN -> main;
            case REPLIES -> main + ":replies";
        };
    }
}
