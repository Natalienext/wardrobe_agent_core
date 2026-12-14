package org.example.core.domain;

import java.util.Optional;

import org.example.core.domain.answer.ConfirmationAnswer;
import org.example.core.domain.answer.HumanAnswer;
import org.example.core.domain.exit.ExitReason;
import org.example.core.domain.journal.JournalEntry;

/** Следующее действие по журналу задачи — результат {@link TaskState#nextAction}. */
public sealed interface NextAction {

    /** Есть {@code run_done}. */
    record Done() implements NextAction {
    }

    /** Нет ни {@code turn_opened(main)}, ни {@code turn_open_failed(main)}: открыть ход памяти с текстом задачи. */
    record OpenTurn(String userText) implements NextAction {
    }

    /** {@code waiting_human} без {@code human_answer}: узнать у человека исход отправки (AC-5). */
    record WaitHuman(JournalEntry.WaitingHuman waiting) implements NextAction {
    }

    /**
     * {@code call_begin} без {@code call_end}: исход неизвестен. {@code answer} — записанный ответ человека на
     * {@code waiting_human} этого вызова; {@code retry} после падения пуст (решение 33).
     */
    record Recover(JournalEntry.CallBegin openCall, Optional<HumanAnswer> answer) implements NextAction {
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

    /**
     * Для вызова последнего ответа записан {@code confirm_answered(no|edit)}, а {@code call_skipped} нет (падение
     * между ними): сразу {@code call_skipped} по записанному ответу, без нового вопроса (решение 31).
     */
    record SkipRecorded(ToolCall call, ConfirmationAnswer answer) implements NextAction {
    }

    /** {@code ExitPolicy.onStep} вернул причину выхода. */
    record Finish(ExitReason reason) implements NextAction {
    }

    record CallModel() implements NextAction {
    }
}
