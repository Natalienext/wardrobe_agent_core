package org.example.core.domain.recovery;

import org.example.core.domain.answer.HumanAnswer;

/** Что делать с вызовом, исход которого неизвестен; решает {@link RecoveryPolicy}, исполняет use case. */
public sealed interface RecoveryDecision {

    /** Повторить с аргументами из {@code call_begin} и этим ключом; {@code null} — у класса нет ключа. */
    record Retry(String key) implements RecoveryDecision {
    }

    /** Спросить инструмент проверки, дошёл ли эффект с этим {@code messageId}. */
    record Check(String checkTool, String messageId) implements RecoveryDecision {
    }

    /** Узнать исход нечем: ждать человека. */
    record AskHuman() implements RecoveryDecision {
    }

    record ApplyHuman(HumanAnswer answer) implements RecoveryDecision {
    }

    /** Повтор уже был: закрыть вызов с неизвестным исходом. */
    record GiveUp() implements RecoveryDecision {
    }
}
