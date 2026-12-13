package org.example.core.domain.exit;

import java.util.Optional;

import org.example.core.domain.ModelReply;
import org.example.core.domain.TaskState;

/** Все условия выхода (К-3): причину выхода создаёт только этот объект. */
public final class ExitPolicy {

    private final Limits limits;

    public ExitPolicy(Limits limits) {
        this.limits = limits;
    }

    public Limits limits() {
        return limits;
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
