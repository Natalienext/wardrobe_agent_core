package org.example.core.domain.recovery;

import java.util.Optional;

import org.example.core.domain.answer.HumanAnswer;
import org.example.core.domain.journal.JournalEntry.CallBegin;
import org.example.core.domain.tool.ToolSpec;

/**
 * Решение по классу инструмента: чтение повторяется, запись — с ключом из {@code call_begin} (I-3), необратимое —
 * только после проверки или ответа человека (I-4).
 */
public class ClassRecoveryPolicy implements RecoveryPolicy {

    @Override
    public RecoveryDecision decide(ToolSpec spec, CallBegin begin, Optional<HumanAnswer> answer) {
        return switch (spec.cls()) {
            case READ, CHECK, WRITE_KEYED -> new RecoveryDecision.Retry(begin.idempotencyKey());
            case IRREVERSIBLE -> answer.<RecoveryDecision>map(RecoveryDecision.ApplyHuman::new)
                    .orElseGet(() -> checkOrAsk(spec, begin));
            case DIALOG -> throw dialog(spec);
        };
    }

    @Override
    public RecoveryDecision onLiveUnknown(ToolSpec spec, CallBegin begin, int retriesDone) {
        return switch (spec.cls()) {
            case READ, CHECK, WRITE_KEYED -> retriesDone == 0
                    ? new RecoveryDecision.Retry(begin.idempotencyKey()) : new RecoveryDecision.GiveUp();
            case IRREVERSIBLE -> checkOrAsk(spec, begin);
            case DIALOG -> throw dialog(spec);
        };
    }

    private static RecoveryDecision checkOrAsk(ToolSpec spec, CallBegin begin) {
        String check = spec.check().orElseThrow();
        return ToolSpec.NO_CHECK.equals(check) ? new RecoveryDecision.AskHuman()
                : new RecoveryDecision.Check(check, begin.idempotencyKey());
    }

    private static IllegalArgumentException dialog(ToolSpec spec) {
        return new IllegalArgumentException(spec.name() + " has no call_begin to recover");
    }
}
