package org.example.core.domain;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.example.core.domain.answer.ConfirmationAnswer;
import org.example.core.domain.answer.HumanAnswer;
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
import org.example.core.domain.journal.JournalEntry.ReminderShown;
import org.example.core.domain.journal.JournalEntry.RunDone;
import org.example.core.domain.journal.JournalEntry.RunResumed;
import org.example.core.domain.journal.JournalEntry.RunStopped;
import org.example.core.domain.journal.JournalEntry.WaitingHuman;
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
        // Раньше строки 3: пока ждём человека, call_begin тоже открыт
        Optional<WaitingHuman> waiting = waitingHuman();
        if (waiting.isPresent()) {
            return new NextAction.WaitHuman(waiting.get());
        }
        Optional<CallBegin> open = openCall();
        if (open.isPresent()) {
            return new NextAction.Recover(open.get(), humanAnswer(open.get().callNo()));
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
            Optional<ConfirmationAnswer> recorded = recordedAnswer(pending.get().id());
            if (recorded.isPresent() && !(recorded.get() instanceof ConfirmationAnswer.Yes)) {
                return new NextAction.SkipRecorded(pending.get(), recorded.get());
            }
            return new NextAction.HandleCall(pending.get(), recorded.isPresent());
        }
        Optional<ExitReason> reason = policy.onStep(this);
        if (reason.isPresent()) {
            return new NextAction.Finish(reason.get());
        }
        return new NextAction.CallModel();
    }

    /**
     * Подъём (решения 12, 22, 23, 26): новый запуск продолжает задачу без {@code run_done}, и её последняя запись —
     * не неотвеченные {@code question_asked}/{@code confirm_asked} и не {@code run_stopped}.
     */
    public boolean isLift() {
        if (runDone().isPresent() || entries.isEmpty()) {
            return false;
        }
        JournalEntry last = entries.getLast();
        return !(last instanceof QuestionAsked || last instanceof ConfirmAsked || last instanceof RunStopped);
    }

    /** Число {@code run_resumed}. */
    public int resumeCount() {
        return (int) entries.stream().filter(RunResumed.class::isInstance).count();
    }

    /** {@code waiting_human} без {@code human_answer} на тот же вызов после него; законченная задача не ждёт. */
    public Optional<WaitingHuman> waitingHuman() {
        int last = lastIndexOf(WaitingHuman.class);
        if (last < 0 || runDone().isPresent()) {
            return Optional.empty();
        }
        WaitingHuman waiting = (WaitingHuman) entries.get(last);
        boolean answered = entries.subList(last + 1, entries.size()).stream()
                .anyMatch(entry -> entry instanceof HumanAnswered answer && answer.callNo() == waiting.callNo());
        return answered ? Optional.empty() : Optional.of(waiting);
    }

    /** После последнего {@code waiting_human} уже показано напоминание (решение 10). */
    public boolean reminderShown() {
        int waiting = lastIndexOf(WaitingHuman.class);
        return waiting >= 0 && lastIndexOf(ReminderShown.class) > waiting;
    }

    /** {@code call_begin} без {@code call_end}; открытым может быть только последний. */
    public Optional<CallBegin> openCall() {
        int last = lastIndexOf(CallBegin.class);
        if (last < 0) {
            return Optional.empty();
        }
        boolean ended = entries.subList(last + 1, entries.size()).stream().anyMatch(CallEnd.class::isInstance);
        return ended ? Optional.empty() : Optional.of((CallBegin) entries.get(last));
    }

    /** Ответ человека на последний {@code waiting_human} вызова. */
    private Optional<HumanAnswer> humanAnswer(int callNo) {
        return entries.subList(lastIndexOf(WaitingHuman.class) + 1, entries.size()).stream()
                .filter(entry -> entry instanceof HumanAnswered answer && answer.callNo() == callNo)
                .map(entry -> ((HumanAnswered) entry).answer())
                .reduce((first, second) -> second);
    }

    /** Последняя запись — ответ человека через {@code core answer}: подъём после ответа, а не после падения. */
    public boolean lastIsCliHumanAnswer() {
        return !entries.isEmpty() && entries.getLast() instanceof HumanAnswered answer
                && answer.via() == JournalEntry.Via.CLI;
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

    /** Ответ на подтверждение вызова, записанный после последнего ответа модели (решения 29, 31). */
    private Optional<ConfirmationAnswer> recordedAnswer(String toolCallId) {
        int last = lastIndexOf(ModelResponse.class);
        return entries.subList(last + 1, entries.size()).stream()
                .filter(entry -> entry instanceof ConfirmAnswered answer && answer.toolCallId().equals(toolCallId))
                .map(entry -> ((ConfirmAnswered) entry).answer())
                .reduce((first, second) -> second);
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
