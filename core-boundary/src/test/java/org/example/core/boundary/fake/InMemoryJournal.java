package org.example.core.boundary.fake;

import java.util.ArrayList;
import java.util.List;

import org.example.core.boundary.port.JournalPort;
import org.example.core.domain.TaskId;
import org.example.core.domain.journal.JournalEntry;

/** Журнал в памяти: порядок записей сохраняется, задачи — в порядке {@code task_received}. */
public class InMemoryJournal implements JournalPort {

    public final List<JournalEntry> entries = new ArrayList<>();

    @Override
    public void append(JournalEntry entry) {
        entries.add(entry);
    }

    @Override
    public List<JournalEntry> readTask(TaskId id) {
        return entries.stream().filter(entry -> entry.taskId().equals(id)).toList();
    }

    @Override
    public List<TaskId> taskIds() {
        return entries.stream().filter(JournalEntry.TaskReceived.class::isInstance).map(JournalEntry::taskId).toList();
    }

    @Override
    public String journalId() {
        return "test-journal";
    }

    /** Записи задачи заданного типа. */
    public <T extends JournalEntry> List<T> of(Class<T> type) {
        return entries.stream().filter(type::isInstance).map(type::cast).toList();
    }
}
