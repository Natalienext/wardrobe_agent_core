package org.example.core.domain.journal;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.example.core.domain.CoreException;
import org.example.core.domain.ModelReply;
import org.example.core.domain.TaskId;
import org.example.core.domain.answer.ConfirmationAnswer;
import org.example.core.domain.answer.HumanAnswer;
import org.example.core.domain.exit.ExitReason;
import org.example.core.domain.tool.ToolClass;

/** Запись журнала: по record на тип раздела 3 design. У каждой — задача и время. */
public sealed interface JournalEntry {

    int MAX_TASK_TEXT = 20_000;

    TaskId taskId();

    Instant at();

    enum TurnKind { MAIN, REPLIES }

    enum CallStatus { OK, ERROR, UNKNOWN, INTERRUPTED }

    enum DecidedBy { TOOL, CHECK, HUMAN, AUTO_CLOSED }

    enum SkipReason { UNKNOWN_TOOL, INVALID_ARGS, TRUNCATED, REFUSED, EDITED }

    enum Via { CLI, CHAT }

    enum ResumeAfter { CRASH, HUMAN_ANSWER }

    enum TurnOutcome { CLOSED, ALREADY_CLOSED, ABANDONED, NOT_FOUND, FOREIGN }

    /** {@code core run}, до всего. Текст — 1..20 000 символов после {@code strip()}, иначе {@code CORE-CLI-006}. */
    record TaskReceived(TaskId taskId, Instant at, String text, String source, String userId, String sessionId)
            implements JournalEntry {
        public TaskReceived {
            base(taskId, at);
            text = text == null ? "" : text.strip();
            if (text.isEmpty() || text.length() > MAX_TASK_TEXT) {
                throw new CoreException("CORE-CLI-006", "task text must be 1..20000 chars");
            }
            require(source != null, "task_received has no source");
        }
    }

    record TurnOpened(TaskId taskId, Instant at, TurnKind kind, String externalId, String turnId,
            boolean recovered, boolean late) implements JournalEntry {
        public TurnOpened {
            base(taskId, at);
            require(kind != null && externalId != null, "turn_opened needs kind and external_id");
        }
    }

    record TurnOpenFailed(TaskId taskId, Instant at, TurnKind kind, boolean late, String code, String reason)
            implements JournalEntry {
        public TurnOpenFailed {
            base(taskId, at);
            require(kind != null && code != null, "turn_open_failed needs kind and code");
        }
    }

    record ModelResponse(TaskId taskId, Instant at, int step, ModelReply reply) implements JournalEntry {
        public ModelResponse {
            base(taskId, at);
            require(step >= 1 && reply != null, "model_response needs step >= 1 and reply");
        }
    }

    record ConfirmAsked(TaskId taskId, Instant at, String toolCallId, String tool, String shown)
            implements JournalEntry {
        public ConfirmAsked {
            base(taskId, at);
            require(toolCallId != null && tool != null && shown != null, "confirm_asked is incomplete");
        }
    }

    record ConfirmAnswered(TaskId taskId, Instant at, String toolCallId, String text, ConfirmationAnswer answer,
            boolean auto) implements JournalEntry {
        public ConfirmAnswered {
            base(taskId, at);
            require(toolCallId != null && text != null && answer != null, "confirm_answered is incomplete");
        }
    }

    /** {@code arguments} — с подставленным ключом; {@code idempotencyKey} — {@code null} для классов без ключа. */
    record CallBegin(TaskId taskId, Instant at, int callNo, String toolCallId, String tool, ToolClass toolClass,
            Map<String, Object> arguments, String idempotencyKey) implements JournalEntry {
        public CallBegin {
            base(taskId, at);
            require(callNo >= 1, "call_begin needs call_no >= 1");
            require(toolCallId != null && tool != null && toolClass != null && arguments != null,
                    "call_begin is incomplete");
            arguments = Collections.unmodifiableMap(new LinkedHashMap<>(arguments));
        }
    }

    record CallEnd(TaskId taskId, Instant at, int callNo, CallStatus status, String result, String errorCode,
            DecidedBy decidedBy, boolean retried) implements JournalEntry {
        public CallEnd {
            base(taskId, at);
            require(callNo >= 1 && status != null && decidedBy != null, "call_end is incomplete");
            result = result == null ? "" : result;
        }
    }

    record CallSkipped(TaskId taskId, Instant at, String toolCallId, String tool, SkipReason reason, String text)
            implements JournalEntry {
        public CallSkipped {
            base(taskId, at);
            require(toolCallId != null && tool != null && reason != null, "call_skipped is incomplete");
            text = text == null ? "" : text;
        }
    }

    record QuestionAsked(TaskId taskId, Instant at, String toolCallId, String question, List<String> options)
            implements JournalEntry {
        public QuestionAsked {
            base(taskId, at);
            require(toolCallId != null && question != null, "question_asked is incomplete");
            options = options == null ? List.of() : List.copyOf(options);
        }
    }

    /** {@code option} — текст выбранного варианта или {@code null} для свободного текста. */
    record UserReply(TaskId taskId, Instant at, String toolCallId, String text, String option)
            implements JournalEntry {
        public UserReply {
            base(taskId, at);
            require(toolCallId != null && text != null && !text.isBlank(), "user_reply needs non-empty text");
        }
    }

    record WaitingHuman(TaskId taskId, Instant at, int callNo, String tool, String messageId, String check,
            String messageText) implements JournalEntry {
        public WaitingHuman {
            base(taskId, at);
            require(callNo >= 1 && tool != null && messageId != null && check != null, "waiting_human is incomplete");
        }
    }

    record HumanAnswered(TaskId taskId, Instant at, int callNo, HumanAnswer answer, Via via)
            implements JournalEntry {
        public HumanAnswered {
            base(taskId, at);
            require(callNo >= 1 && answer != null && via != null, "human_answer is incomplete");
        }
    }

    record ReminderShown(TaskId taskId, Instant at, TaskId duringTask) implements JournalEntry {
        public ReminderShown {
            base(taskId, at);
            require(duringTask != null, "reminder_shown needs during_task");
        }
    }

    record RunResumed(TaskId taskId, Instant at, int resumeNo, ResumeAfter after) implements JournalEntry {
        public RunResumed {
            base(taskId, at);
            require(resumeNo >= 1 && after != null, "run_resumed is incomplete");
        }
    }

    record RunStopped(TaskId taskId, Instant at, String reason, String code) implements JournalEntry {
        public RunStopped {
            base(taskId, at);
            require(reason != null && code != null, "run_stopped is incomplete");
        }
    }

    /** {@code doneCalls}/{@code uncertainCalls} заполнены для {@code parked}, иначе пусты. */
    record RunDone(TaskId taskId, Instant at, ExitReason reason, String finalText, List<Integer> doneCalls,
            List<Integer> uncertainCalls) implements JournalEntry {
        public RunDone {
            base(taskId, at);
            require(reason != null, "run_done needs reason");
            finalText = finalText == null ? "" : finalText;
            doneCalls = doneCalls == null ? List.of() : List.copyOf(doneCalls);
            uncertainCalls = uncertainCalls == null ? List.of() : List.copyOf(uncertainCalls);
        }
    }

    record TurnClosed(TaskId taskId, Instant at, TurnKind kind, TurnOutcome outcome, String note)
            implements JournalEntry {
        public TurnClosed {
            base(taskId, at);
            require(kind != null && outcome != null, "turn_closed is incomplete");
        }
    }

    private static void base(TaskId taskId, Instant at) {
        require(taskId != null, "journal entry has no task_id");
        require(at != null, "journal entry of " + taskId + " has no time");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
