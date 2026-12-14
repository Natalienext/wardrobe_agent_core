package org.example.core.domain.recovery;

import java.util.Optional;

import org.example.core.domain.answer.HumanAnswer;
import org.example.core.domain.journal.JournalEntry.CallBegin;
import org.example.core.domain.tool.ToolSpec;

/** Решения по вызову без ясного исхода (раздел 2 design). */
public interface RecoveryPolicy {

    /** {@code call_begin} без {@code call_end} после рестарта; {@code answer} — ответ человека, если он уже есть. */
    RecoveryDecision decide(ToolSpec spec, CallBegin begin, Optional<HumanAnswer> answer);

    /** Таймаут или {@code Unknown} в живом процессе; {@code retriesDone} — сколько повторов этого вызова уже было. */
    RecoveryDecision onLiveUnknown(ToolSpec spec, CallBegin begin, int retriesDone);
}
