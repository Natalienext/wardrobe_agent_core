package org.example.core.domain.exit;

import java.util.Optional;

import org.example.core.domain.ModelReply;
import org.example.core.domain.TaskState;
import org.example.core.domain.journal.JournalEntry;

/** Все условия выхода (К-3): причину выхода создаёт только этот объект. */
public final class ExitPolicy {

    /** Команда запуска: {@code core run} или {@code core resume}. */
    public enum Mode { RUN, RESUME }

    /** Решение для незаконченной задачи на старте (раздел 6, шаг 4). */
    public sealed interface StartDecision {

        /** Ждёт человека без ответа: не поднимается. */
        record Skip() implements StartDecision {
        }

        record Finish(ExitReason reason) implements StartDecision {
        }

        /** Продолжить; {@code lift} — писать {@code run_resumed} с {@code after}. */
        record Resume(boolean lift, JournalEntry.ResumeAfter after) implements StartDecision {
        }
    }

    private final Limits limits;

    public ExitPolicy(Limits limits) {
        this.limits = limits;
    }

    public Limits limits() {
        return limits;
    }

    /**
     * На старте для задачи без {@code run_done}: ждёт человека без ответа → {@code Finish(AUTO_CLOSED)}, если это
     * {@code RUN} и напоминание уже было (AC-7), иначе {@code Skip}; подъём при
     * {@code resumeCount ≥ maxResumes} → {@code Finish(PARKED)} (AC-9); иначе {@code Resume(lift, after)}.
     */
    public StartDecision onStart(TaskState state, Mode mode) {
        if (state.waitingHuman().isPresent()) {
            return mode == Mode.RUN && state.reminderShown()
                    ? new StartDecision.Finish(ExitReason.AUTO_CLOSED) : new StartDecision.Skip();
        }
        if (state.isLift() && state.resumeCount() >= limits.maxResumes()) {
            return new StartDecision.Finish(ExitReason.PARKED);
        }
        return new StartDecision.Resume(state.isLift(), state.lastIsCliHumanAnswer()
                ? JournalEntry.ResumeAfter.HUMAN_ANSWER : JournalEntry.ResumeAfter.CRASH);
    }

    /** Исход отправки неизвестен, а человек не ответил: Enter или нет терминала (AC-5). */
    public ExitReason onHumanDeferred() {
        return ExitReason.NEEDS_HUMAN;
    }

    /** Перед вызовом модели: итог текстом (AC-17), затем ошибки подряд, токены, вызовы модели (AC-8). */
    public Optional<ExitReason> onStep(TaskState state) {
        Optional<ModelReply> last = state.lastReply();
        if (last.isPresent() && last.get().calls().isEmpty() && !last.get().text().isBlank() && !last.get().cut()) {
            return Optional.of(ExitReason.DONE);
        }
        TaskState.Counters counters = state.counters();
        if (counters.errorsInRow() >= limits.maxErrorsInRow()) {
            return Optional.of(ExitReason.ERRORS_IN_ROW);
        }
        if (counters.tokens() >= limits.maxTokens()) {
            return Optional.of(ExitReason.BUDGET);
        }
        if (counters.modelCalls() >= limits.maxModelCalls()) {
            return Optional.of(ExitReason.MAX_TURNS);
        }
        return Optional.empty();
    }
}
