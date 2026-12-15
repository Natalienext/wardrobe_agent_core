package org.example.core.adapter.fault;

import java.util.List;

import org.example.core.boundary.port.JournalPort;
import org.example.core.domain.TaskId;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.CallBegin;
import org.example.core.domain.journal.JournalEntry.CallEnd;

/** Падение после коммита {@code call_begin} или {@code call_end}. */
public final class KillingJournal implements JournalPort {

    private final JournalPort delegate;
    private final KillSwitch kill;

    public KillingJournal(JournalPort delegate, KillSwitch kill) {
        this.delegate = delegate;
        this.kill = kill;
    }

    @Override
    public void append(JournalEntry entry) {
        delegate.append(entry);
        if (entry instanceof CallBegin begin) {
            kill.reached(KillSwitch.Point.AFTER_BEGIN, begin.tool());
        } else if (entry instanceof CallEnd end) {
            kill.reached(KillSwitch.Point.AFTER_END, tool(end));
        }
    }

    /** В {@code call_end} имени нет — оно в {@code call_begin} с тем же номером. */
    private String tool(CallEnd end) {
        return delegate.readTask(end.taskId()).stream().filter(CallBegin.class::isInstance).map(CallBegin.class::cast)
                .filter(begin -> begin.callNo() == end.callNo()).map(CallBegin::tool).findFirst().orElseThrow();
    }

    @Override
    public List<JournalEntry> readTask(TaskId id) {
        return delegate.readTask(id);
    }

    @Override
    public List<TaskId> taskIds() {
        return delegate.taskIds();
    }

    @Override
    public String journalId() {
        return delegate.journalId();
    }
}
