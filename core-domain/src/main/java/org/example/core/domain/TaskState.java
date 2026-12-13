package org.example.core.domain;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.example.core.domain.answer.ConfirmationAnswer;
import org.example.core.domain.exit.ExitPolicy;
import org.example.core.domain.exit.ExitReason;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.CallBegin;
import org.example.core.domain.journal.JournalEntry.CallEnd;
import org.example.core.domain.journal.JournalEntry.CallSkipped;
import org.example.core.domain.journal.JournalEntry.ConfirmAsked;
import org.example.core.domain.journal.JournalEntry.ConfirmAnswered;
import org.example.core.domain.journal.JournalEntry.HumanAnswered;
import org.example.core.domain.journal.JournalEntry.ModelResponse;
import org.example.core.domain.journal.JournalEntry.QuestionAsked;
import org.example.core.domain.journal.JournalEntry.RunDone;
import org.example.core.domain.journal.JournalEntry.UserReply;

/** Состояние задачи — свёртка её записей журнала. Порядок записей проверяется, иначе {@code CORE-JRN-003}. */
public final class TaskState {

    /** Счётчики решения 11, вычисленные из журнала. */
    public record Counters(int modelCalls, long tokens, int errorsInRow) {
    }

    private final List<JournalEntry> entries;

    private TaskState(List<JournalEntry> entries) {
        this.entries = entries;
    }

    public static TaskState from(List<JournalEntry> entries) {
        List<JournalEntry> copy = List.copyOf(entries);
        checkOrder(copy);
        return new TaskState(copy);
    }

    public List<JournalEntry> entries() {
        return entries;
    }

    public NextAction nextAction(ExitPolicy policy) {
        if (runDone().isPresent()) {
            return new NextAction.Done();
        }
        Optional<ConfirmAsked> unconfirmed = unansweredConfirm();
        if (unconfirmed.isPresent()) {
            return new NextAction.AskConfirmAgain(unconfirmed.get());
        }
        Optional<QuestionAsked> unanswered = unansweredQuestion();
        if (unanswered.isPresent()) {
            return new NextAction.AskQuestionAgain(unanswered.get());
        }
        Optional<ToolCall> pending = pendingCall();
        if (pending.isPresent()) {
            return new NextAction.HandleCall(pending.get(), confirmedYes(pending.get().id()));
        }
        Optional<ExitReason> reason = policy.onStep(this);
        if (reason.isPresent()) {
            return new NextAction.Finish(reason.get());
        }
        return new NextAction.CallModel();
    }

    public Optional<RunDone> runDone() {
        return entries.stream().filter(RunDone.class::isInstance).map(RunDone.class::cast).findFirst();
    }

    /** Последний ответ модели в журнале. */
    public Optional<ModelReply> lastReply() {
        int last = lastIndexOf(ModelResponse.class);
        return last < 0 ? Optional.empty() : Optional.of(((ModelResponse) entries.get(last)).reply());
    }

    public Counters counters() {
        long tokens = 0;
        int modelCalls = 0;
        for (JournalEntry entry : entries) {
            if (entry instanceof ModelResponse response) {
                tokens += response.reply().usage().total();
                modelCalls++;
            } else if (resetsModelCalls(entry)) {
                modelCalls = 0;
            }
        }
        return new Counters(modelCalls, tokens, errorsInRow());
    }

    private static boolean resetsModelCalls(JournalEntry entry) {
        return entry instanceof UserReply
                || entry instanceof ConfirmAnswered answered && !answered.auto()
                || entry instanceof HumanAnswered;
    }

    private int errorsInRow() {
        int errors = 0;
        for (int i = entries.size() - 1; i >= 0; i--) {
            JournalEntry entry = entries.get(i);
            if (entry instanceof UserReply || entry instanceof CallEnd end && end.status() == JournalEntry.CallStatus.OK) {
                break;
            }
            if (isError(entry)) {
                errors++;
            }
        }
        return errors;
    }

    private static boolean isError(JournalEntry entry) {
        return switch (entry) {
            case CallEnd end -> end.status() == JournalEntry.CallStatus.ERROR
                    || end.status() == JournalEntry.CallStatus.UNKNOWN;
            case CallSkipped skipped -> switch (skipped.reason()) {
                case UNKNOWN_TOOL, INVALID_ARGS, TRUNCATED -> true;
                case REFUSED, EDITED -> false;
            };
            case ModelResponse response -> response.reply().empty();
            default -> false;
        };
    }

    /** Последний {@code confirm_asked}, после которого нет {@code confirm_answered} на тот же вызов. */
    private Optional<ConfirmAsked> unansweredConfirm() {
        int last = lastIndexOf(ConfirmAsked.class);
        if (last < 0) {
            return Optional.empty();
        }
        ConfirmAsked asked = (ConfirmAsked) entries.get(last);
        boolean answered = entries.subList(last + 1, entries.size()).stream()
                .anyMatch(entry -> entry instanceof ConfirmAnswered answer
                        && answer.toolCallId().equals(asked.toolCallId()));
        return answered ? Optional.empty() : Optional.of(asked);
    }

    /** После последнего ответа модели для вызова записано «да» (решение 29). */
    private boolean confirmedYes(String toolCallId) {
        int last = lastIndexOf(ModelResponse.class);
        return entries.subList(last + 1, entries.size()).stream()
                .anyMatch(entry -> entry instanceof ConfirmAnswered answer && answer.toolCallId().equals(toolCallId)
                        && answer.answer() instanceof ConfirmationAnswer.Yes);
    }

    /** Последний {@code question_asked}, после которого нет {@code user_reply} на тот же вызов. */
    private Optional<QuestionAsked> unansweredQuestion() {
        int last = lastIndexOf(QuestionAsked.class);
        if (last < 0) {
            return Optional.empty();
        }
        QuestionAsked question = (QuestionAsked) entries.get(last);
        boolean answered = entries.subList(last + 1, entries.size()).stream()
                .anyMatch(entry -> entry instanceof UserReply reply && reply.toolCallId().equals(question.toolCallId()));
        return answered ? Optional.empty() : Optional.of(question);
    }

    /** Первый вызов последнего ответа модели, у которого после этого ответа нет результата. */
    private Optional<ToolCall> pendingCall() {
        int last = lastIndexOf(ModelResponse.class);
        if (last < 0) {
            return Optional.empty();
        }
        Set<String> answered = new HashSet<>();
        Set<Integer> endedCalls = new HashSet<>();
        for (JournalEntry entry : entries.subList(last + 1, entries.size())) {
            if (entry instanceof CallEnd end) {
                endedCalls.add(end.callNo());
            }
        }
        for (JournalEntry entry : entries.subList(last + 1, entries.size())) {
            switch (entry) {
                case CallSkipped skipped -> answered.add(skipped.toolCallId());
                case UserReply reply -> answered.add(reply.toolCallId());
                case CallBegin begin when endedCalls.contains(begin.callNo()) -> answered.add(begin.toolCallId());
                default -> {
                }
            }
        }
        ModelReply reply = ((ModelResponse) entries.get(last)).reply();
        return reply.calls().stream().filter(call -> !answered.contains(call.id())).findFirst();
    }

    private int lastIndexOf(Class<? extends JournalEntry> type) {
        for (int i = entries.size() - 1; i >= 0; i--) {
            if (type.isInstance(entries.get(i))) {
                return i;
            }
        }
        return -1;
    }

    private static void checkOrder(List<JournalEntry> entries) {
        Set<Integer> begun = new HashSet<>();
        Set<Integer> ended = new HashSet<>();
        Integer open = null;
        boolean done = false;
        for (int i = 0; i < entries.size(); i++) {
            JournalEntry entry = entries.get(i);
            int seq = i + 1;
            if (done && !(entry instanceof JournalEntry.TurnOpened || entry instanceof JournalEntry.TurnOpenFailed
                    || entry instanceof JournalEntry.TurnClosed)) {
                throw broken(seq, "entry after run_done");
            }
            switch (entry) {
                case CallBegin begin -> {
                    if (open != null) {
                        throw broken(seq, "call_begin " + begin.callNo() + " while call " + open + " is open");
                    }
                    if (!begun.add(begin.callNo())) {
                        throw broken(seq, "second call_begin " + begin.callNo());
                    }
                    open = begin.callNo();
                }
                case CallEnd end -> {
                    if (!begun.contains(end.callNo())) {
                        throw broken(seq, "call_end " + end.callNo() + " without call_begin");
                    }
                    if (!ended.add(end.callNo())) {
                        throw broken(seq, "second call_end " + end.callNo());
                    }
                    if (Integer.valueOf(end.callNo()).equals(open)) {
                        open = null;
                    }
                }
                case RunDone runDone -> done = true;
                default -> {
                }
            }
        }
    }

    private static CoreException broken(int seq, String rule) {
        return new CoreException("CORE-JRN-003", "journal order broken at " + seq + ": " + rule);
    }
}
