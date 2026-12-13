package org.example.core.boundary.port;

import java.util.List;

import org.example.core.domain.TaskId;
import org.example.core.domain.journal.JournalEntry;

public interface JournalPort {

    /** Возврат — запись на диске (после COMMIT). */
    void append(JournalEntry entry);

    List<JournalEntry> readTask(TaskId id);

    /** Задачи в порядке {@code task_received}. */
    List<TaskId> taskIds();

    String journalId();
}
