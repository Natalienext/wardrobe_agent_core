package org.example.core.adapter.fault;

import java.util.Optional;

import org.example.core.domain.answer.HumanAnswer;
import org.example.core.domain.journal.JournalEntry.CallBegin;
import org.example.core.domain.recovery.RecoveryDecision;
import org.example.core.domain.recovery.RecoveryPolicy;
import org.example.core.domain.tool.ToolSpec;

/**
 * Мутация 7b: отправка с неизвестным исходом повторяется сразу, без проверки и вопроса человеку. Намеренно сломанное
 * ядро: матрица обязана показать второй эффект.
 */
public final class BlindRetryRecoveryPolicy implements RecoveryPolicy {

    private final RecoveryPolicy delegate;

    public BlindRetryRecoveryPolicy(RecoveryPolicy delegate) {
        this.delegate = delegate;
    }

    @Override
    public RecoveryDecision decide(ToolSpec spec, CallBegin begin, Optional<HumanAnswer> answer) {
        return mutate(begin, delegate.decide(spec, begin, answer), 0);
    }

    @Override
    public RecoveryDecision onLiveUnknown(ToolSpec spec, CallBegin begin, int retriesDone) {
        return mutate(begin, delegate.onLiveUnknown(spec, begin, retriesDone), retriesDone);
    }

    /** Повтор — один: иначе цикл при недоступном сервере не кончился бы. */
    private static RecoveryDecision mutate(CallBegin begin, RecoveryDecision decision, int retriesDone) {
        return switch (decision) {
            case RecoveryDecision.Check check -> blind(begin, retriesDone);
            case RecoveryDecision.AskHuman ask -> blind(begin, retriesDone);
            case RecoveryDecision.Retry retry -> retry;
            case RecoveryDecision.ApplyHuman human -> human;
            case RecoveryDecision.GiveUp giveUp -> giveUp;
        };
    }

    private static RecoveryDecision blind(CallBegin begin, int retriesDone) {
        return retriesDone == 0 ? new RecoveryDecision.Retry(begin.idempotencyKey()) : new RecoveryDecision.GiveUp();
    }
}
