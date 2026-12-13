package org.example.core.domain;

import org.example.core.domain.exit.ExitReason;
import org.example.core.domain.journal.JournalEntry;

/** Следующее действие по журналу задачи — результат {@link TaskState#nextAction}. */
public sealed interface NextAction {

    /** Есть {@code run_done}. */
    record Done() implements NextAction {
    }

    /** {@code confirm_asked} без {@code confirm_answered}: показать записанное подтверждение снова (AC-14). */
    record AskConfirmAgain(JournalEntry.ConfirmAsked confirm) implements NextAction {
    }

    /** {@code question_asked} без {@code user_reply}: задать записанный вопрос снова (AC-14). */
    record AskQuestionAgain(JournalEntry.QuestionAsked question) implements NextAction {
    }

    /**
     * В последнем ответе модели есть вызов без результата: исполнить его, модель не звать. {@code confirmed} — для
     * вызова уже записан {@code confirm_answered(yes)} (решение 29).
     */
    record HandleCall(ToolCall call, boolean confirmed) implements NextAction {
    }

    /** {@code ExitPolicy.onStep} вернул причину выхода. */
    record Finish(ExitReason reason) implements NextAction {
    }

    record CallModel() implements NextAction {
    }
}
