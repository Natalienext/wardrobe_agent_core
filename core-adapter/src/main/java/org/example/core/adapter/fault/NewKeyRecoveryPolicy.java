package org.example.core.adapter.fault;

import java.util.Optional;

import org.example.core.boundary.port.JournalPort;
import org.example.core.domain.TaskState;
import org.example.core.domain.answer.HumanAnswer;
import org.example.core.domain.journal.JournalEntry.CallBegin;
import org.example.core.domain.recovery.RecoveryDecision;
import org.example.core.domain.recovery.RecoveryPolicy;
import org.example.core.domain.tool.ToolSpec;

/**
 * Мутация 7a: повтор с новым ключом {@code <ключ>:m<номер подъёма>} вместо ключа из {@code call_begin}. Намеренно
 * сломанное ядро: матрица обязана показать второй эффект.
 */
public final class NewKeyRecoveryPolicy implements RecoveryPolicy {

    private final RecoveryPolicy delegate;
    private final JournalPort journal;

    public NewKeyRecoveryPolicy(RecoveryPolicy delegate, JournalPort journal) {
        this.delegate = delegate;
        this.journal = journal;
    }

    @Override
    public RecoveryDecision decide(ToolSpec spec, CallBegin begin, Optional<HumanAnswer> answer) {
        return mutate(begin, delegate.decide(spec, begin, answer));
    }

    @Override
    public RecoveryDecision onLiveUnknown(ToolSpec spec, CallBegin begin, int retriesDone) {
        return mutate(begin, delegate.onLiveUnknown(spec, begin, retriesDone));
    }

    private RecoveryDecision mutate(CallBegin begin, RecoveryDecision decision) {
        if (decision instanceof RecoveryDecision.Retry retry && retry.key() != null) {
            int resumeNo = TaskState.from(journal.readTask(begin.taskId())).resumeCount();
            return new RecoveryDecision.Retry(retry.key() + ":m" + resumeNo);
        }
        return decision;
    }
}
