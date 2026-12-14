package org.example.core.boundary.usecase;

import java.time.Clock;
import java.util.List;

import org.example.core.boundary.port.JournalPort;
import org.example.core.domain.CoreException;
import org.example.core.domain.TaskId;
import org.example.core.domain.TaskState;
import org.example.core.domain.answer.HumanAnswer;
import org.example.core.domain.journal.JournalEntry;

/**
 * {@code core answer <task> sent|retry|skip}: ответ человека про отправку с неизвестным исходом. Пишет только
 * {@code human_answer}; {@code call_end} пишет следующий {@code core resume} (Пр-1).
 */
public class AnswerUseCase {

    private final JournalPort journal;
    private final Clock clock;

    public AnswerUseCase(JournalPort journal, Clock clock) {
        this.journal = journal;
        this.clock = clock;
    }

    public void answer(String rawTaskId, String rawAnswer) {
        TaskId taskId = new TaskId(rawTaskId);
        HumanAnswer answer = HumanAnswer.parseCli(rawAnswer);
        List<JournalEntry> entries = journal.readTask(taskId);
        if (entries.isEmpty()) {
            throw new CoreException("CORE-CLI-002", "task " + taskId + " not found");
        }
        JournalEntry.WaitingHuman waiting = TaskState.from(entries).waitingHuman().orElseThrow(
                () -> new CoreException("CORE-CLI-003", "task " + taskId + " is not waiting for human"));
        journal.append(new JournalEntry.HumanAnswered(taskId, clock.instant(), waiting.callNo(), answer,
                JournalEntry.Via.CLI));
    }
}
