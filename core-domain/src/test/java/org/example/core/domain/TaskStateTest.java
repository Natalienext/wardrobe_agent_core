package org.example.core.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.example.core.domain.Fixtures.NOW;
import static org.example.core.domain.Fixtures.TASK;
import static org.example.core.domain.Fixtures.asked;
import static org.example.core.domain.Fixtures.assertCode;
import static org.example.core.domain.Fixtures.begin;
import static org.example.core.domain.Fixtures.call;
import static org.example.core.domain.Fixtures.end;
import static org.example.core.domain.Fixtures.opened;
import static org.example.core.domain.Fixtures.received;
import static org.example.core.domain.Fixtures.reply;
import static org.example.core.domain.Fixtures.response;
import static org.example.core.domain.Fixtures.state;
import static org.example.core.domain.Fixtures.userReply;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.example.core.domain.answer.ConfirmationAnswer;
import org.example.core.domain.answer.HumanAnswer;
import org.example.core.domain.exit.ExitPolicy;
import org.example.core.domain.exit.ExitReason;
import org.example.core.domain.exit.Limits;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.CallStatus;
import org.example.core.domain.journal.JournalEntry.TurnKind;
import org.example.core.domain.memory.TurnOp;
import org.junit.jupiter.api.Test;

class TaskStateTest {

    private static final ExitPolicy POLICY = new ExitPolicy(new Limits(20, 100_000, 3, 5));

    private static JournalEntry.TurnOpenFailed openFailed(boolean late) {
        return new JournalEntry.TurnOpenFailed(TASK, NOW, TurnKind.MAIN, late, "CORE-MEM-001", "timeout");
    }

    private static JournalEntry.TurnClosed closed(TurnKind kind) {
        return new JournalEntry.TurnClosed(TASK, NOW, kind, JournalEntry.TurnOutcome.CLOSED, null);
    }

    private static JournalEntry.RunDone done(ExitReason reason, String text) {
        return new JournalEntry.RunDone(TASK, NOW, reason, text, List.of(), List.of());
    }

    private static JournalEntry.UserReply freeText(String text) {
        return new JournalEntry.UserReply(TASK, NOW, "q", text, null);
    }

    @Test
    void newTaskOpensMemoryTurnOnce() {
        assertThat(state(received()).nextAction(POLICY)).isEqualTo(new NextAction.OpenTurn("добавь бежевый тренч"));
        assertThat(state(received(), openFailed(false)).nextAction(POLICY)).isEqualTo(new NextAction.CallModel());
    }

    @Test
    void repliesTurnHoldsOnlyFreeText() {
        JournalEntry edit = new JournalEntry.ConfirmAnswered(TASK, NOW, "c", "с поясом",
                new ConfirmationAnswer.Edit("с поясом"), false);
        JournalEntry yes = new JournalEntry.ConfirmAnswered(TASK, NOW, "c", "1", new ConfirmationAnswer.Yes(), false);

        assertThat(state(received(), userReply("q"), freeText("не ношу юбки"), edit, yes).repliesText())
                .contains("не ношу юбки\nс поясом");
        assertThat(state(received(), freeText("а".repeat(15_000)), freeText("б".repeat(10_000))).repliesText())
                .hasValueSatisfying(text -> assertThat(text).hasSize(20_000).endsWith("б").startsWith("а"));
    }

    @Test
    void onlyDigitsGiveNoRepliesTurn() {
        TaskState state = state(received(), opened(), userReply("q"), done(ExitReason.DONE, "итог"),
                closed(TurnKind.MAIN));

        assertThat(state.repliesText()).isEmpty();
        assertThat(state.turnOps()).isEmpty();
    }

    @Test
    void turnOpsFollowWhatIsAlreadyJournaled() {
        JournalEntry replies = new JournalEntry.TurnOpened(TASK, NOW, TurnKind.REPLIES, "j:t-42:replies", "t-002",
                false, false);
        JournalEntry done = done(ExitReason.BUDGET, "");
        JournalEntry text = freeText("не ношу юбки");

        assertThat(state(received(), opened(), text).turnOps()).isEmpty();
        assertThat(state(received(), openFailed(false), done).turnOps())
                .containsExactly(new TurnOp.LateOpenMain("добавь бежевый тренч"));
        assertThat(state(received(), openFailed(false), done, openFailed(true)).turnOps()).isEmpty();
        assertThat(state(received(), opened(), text, done).turnOps()).containsExactly(
                new TurnOp.CloseMain("задача не завершена: budget"), new TurnOp.OpenReplies("не ношу юбки"));
        assertThat(state(received(), opened(), text, done, closed(TurnKind.MAIN), replies).turnOps())
                .containsExactly(new TurnOp.CloseReplies("задача: budget"));
        assertThat(state(received(), opened(), text, done, closed(TurnKind.MAIN), replies, closed(TurnKind.REPLIES))
                .turnOps()).isEmpty();
        assertThat(state(received(), opened(), done(ExitReason.DONE, "итог")).turnOps())
                .containsExactly(new TurnOp.CloseMain("итог"));
    }

    @Test
    void turnEntriesDoNotChangeWhetherRestartIsLift() {
        JournalEntry.HumanAnswered answer = new JournalEntry.HumanAnswered(TASK, NOW, 1, HumanAnswer.RETRY,
                JournalEntry.Via.CLI);

        assertThat(state(received(), opened(), asked("q"), closed(TurnKind.MAIN)).isLift()).isFalse();
        assertThat(state(received(), opened(), answer, closed(TurnKind.MAIN)).lastIsCliHumanAnswer()).isTrue();
        assertThat(state(received(), opened()).isLift()).isTrue();
    }

    @Test
    void recallQueryIsTaskTextAndHeadOfLastResult() {
        JournalEntry.CallEnd end = new JournalEntry.CallEnd(TASK, NOW, 1, CallStatus.OK, "р".repeat(499) + "\uD83D\uDC57",
                null, JournalEntry.DecidedBy.TOOL, false);

        assertThat(state(received()).recallQuery()).isEqualTo("добавь бежевый тренч");
        assertThat(state(received(), userReply("q")).recallQuery()).isEqualTo("добавь бежевый тренч\nбежевый");
        assertThat(state(received(), begin(1, "c"), end).recallQuery())
                .isEqualTo("добавь бежевый тренч\n" + "р".repeat(499));
    }

    @Test
    void newTaskCallsModel() {
        assertThat(state(received(), opened()).nextAction(POLICY)).isEqualTo(new NextAction.CallModel());
    }

    @Test
    void journaledModelReplyIsNotRequestedAgain() {
        ToolCall search = call("call_a1", "wardrobe_search");
        TaskState state = state(received(), opened(), response(1, search));

        assertThat(state.nextAction(POLICY)).isEqualTo(new NextAction.HandleCall(search, false));
    }

    @Test
    void secondCallOfReplyIsHandledAfterFirstHasResult() {
        ToolCall first = call("call_a1", "wardrobe_search");
        ToolCall second = call("call_a2", "wardrobe_search");
        TaskState state = state(received(), opened(), response(1, first, second), begin(1, "call_a1"), end(1, CallStatus.OK));

        assertThat(state.nextAction(POLICY)).isEqualTo(new NextAction.HandleCall(second, false));
    }

    @Test
    void recordedRefusalWithoutSkipIsSkippedWithoutQuestion() {
        ToolCall add = call("call_b2", "wardrobe_add_item");
        TaskState state = state(received(), opened(), response(1, add),
                new JournalEntry.ConfirmAsked(TASK, NOW, "call_b2", "wardrobe_add_item", "?"),
                new JournalEntry.ConfirmAnswered(TASK, NOW, "call_b2", "правка", new ConfirmationAnswer.Edit("правка"),
                        false));

        assertThat(state.nextAction(POLICY))
                .isEqualTo(new NextAction.SkipRecorded(add, new ConfirmationAnswer.Edit("правка")));
    }

    @Test
    void openCallIsRecoveredBeforeAnythingElse() {
        JournalEntry.CallBegin open = begin(1, "call_a1");
        TaskState state = state(received(), opened(), response(1, call("call_a1", "wardrobe_search")), open);

        assertThat(state.nextAction(POLICY)).isEqualTo(new NextAction.Recover(open, Optional.empty()));
    }

    @Test
    void openCallWaitsForHumanThenIsRecoveredWithLastAnswer() {
        JournalEntry.CallBegin open = begin(1, "call_a1");
        JournalEntry.WaitingHuman waiting = new JournalEntry.WaitingHuman(TASK, NOW, 1, "outfit_send", "t-42:1",
                "unknown", "образ");
        JournalEntry.HumanAnswered retry = new JournalEntry.HumanAnswered(TASK, NOW, 1, HumanAnswer.RETRY,
                JournalEntry.Via.CHAT);
        JournalEntry.ModelResponse response = response(1, call("call_a1", "outfit_send"));

        assertThat(state(received(), opened(), response, open, waiting).nextAction(POLICY))
                .isEqualTo(new NextAction.WaitHuman(waiting));
        assertThat(state(received(), opened(), response, open, waiting, retry).nextAction(POLICY))
                .isEqualTo(new NextAction.Recover(open, Optional.of(HumanAnswer.RETRY)));
        assertThat(state(received(), opened(), response, open, waiting, retry, waiting).nextAction(POLICY))
                .isEqualTo(new NextAction.WaitHuman(waiting));
    }

    @Test
    void humanRetryActsOnceButSentAndSkipAreReused() {
        JournalEntry.CallBegin open = begin(1, "call_a1");
        JournalEntry.RunResumed afterAnswer = new JournalEntry.RunResumed(TASK, NOW, 1,
                JournalEntry.ResumeAfter.HUMAN_ANSWER);
        JournalEntry.RunResumed afterCrash = new JournalEntry.RunResumed(TASK, NOW, 2,
                JournalEntry.ResumeAfter.CRASH);

        assertThat(answered(open, HumanAnswer.RETRY, afterAnswer)).contains(HumanAnswer.RETRY);
        assertThat(answered(open, HumanAnswer.RETRY, afterAnswer, afterCrash)).isEmpty();
        assertThat(answered(open, HumanAnswer.SENT, afterAnswer, afterCrash)).contains(HumanAnswer.SENT);
        assertThat(answered(open, HumanAnswer.SKIP, afterAnswer, afterCrash)).contains(HumanAnswer.SKIP);
    }

    private static Optional<HumanAnswer> answered(JournalEntry.CallBegin open, HumanAnswer answer,
            JournalEntry... later) {
        List<JournalEntry> entries = new ArrayList<>(List.of(received(), opened(), response(1, call("call_a1", "outfit_send")),
                open, new JournalEntry.WaitingHuman(TASK, NOW, 1, "outfit_send", "t-42:1", "unknown", "образ"),
                new JournalEntry.HumanAnswered(TASK, NOW, 1, answer, JournalEntry.Via.CLI)));
        entries.addAll(List.of(later));
        return ((NextAction.Recover) TaskState.from(entries).nextAction(POLICY)).answer();
    }

    @Test
    void restartOnUnansweredQuestionIsNotLift() {
        TaskState question = state(received(), response(1, call("q", "ask_user")), asked("q"));
        TaskState confirm = state(received(), response(1, call("c", "wardrobe_add_item")),
                new JournalEntry.ConfirmAsked(TASK, NOW, "c", "wardrobe_add_item", "?"));
        TaskState answered = state(received(), response(1, call("q", "ask_user")), asked("q"), userReply("q"));

        assertThat(question.isLift()).isFalse();
        assertThat(confirm.isLift()).isFalse();
        assertThat(answered.isLift()).isTrue();
    }

    @Test
    void modelUnavailableDoesNotCountLift() {
        TaskState stopped = state(received(), new JournalEntry.RunStopped(TASK, NOW, "model_unavailable",
                "CORE-MDL-001"));

        assertThat(stopped.isLift()).isFalse();
        assertThat(state(received()).isLift()).isTrue();
    }

    @Test
    void finishedTaskIsNotLiftAndResumesAreCounted() {
        TaskState resumed = state(received(), new JournalEntry.RunResumed(TASK, NOW, 1,
                JournalEntry.ResumeAfter.CRASH), new JournalEntry.RunResumed(TASK, NOW, 2,
                JournalEntry.ResumeAfter.CRASH), response(1, reply("итог", 10)),
                new JournalEntry.RunDone(TASK, NOW, ExitReason.DONE, "итог", List.of(), List.of()));

        assertThat(resumed.isLift()).isFalse();
        assertThat(resumed.resumeCount()).isEqualTo(2);
    }

    @Test
    void allCallsAnsweredCallsModel() {
        TaskState state = state(received(), opened(), response(1, call("call_a1", "ask_user")), asked("call_a1"),
                userReply("call_a1"));

        assertThat(state.nextAction(POLICY)).isEqualTo(new NextAction.CallModel());
    }

    @Test
    void runDoneIsDone() {
        TaskState state = state(received(), opened(), response(1, reply("итог", 10)),
                new JournalEntry.RunDone(TASK, NOW, ExitReason.DONE, "итог", null, null));

        assertThat(state.nextAction(POLICY)).isEqualTo(new NextAction.Done());
    }

    @Test
    void exitReasonFinishesTask() {
        TaskState state = state(received(), opened(), response(1, reply("итог", 10)));

        assertThat(state.nextAction(POLICY)).isEqualTo(new NextAction.Finish(ExitReason.DONE));
    }

    @Test
    void userReplyResetsModelCallCount() {
        TaskState state = state(received(), response(1, call("call_a1", "ask_user")), asked("call_a1"),
                userReply("call_a1"), response(2, call("call_a2", "wardrobe_search")));

        assertThat(state.counters().modelCalls()).isEqualTo(1);
        assertThat(state.counters().tokens()).isEqualTo(20);
    }

    @Test
    void manualConfirmationResetsModelCallsButAutoDoesNot() {
        JournalEntry manual = new JournalEntry.ConfirmAnswered(TASK, NOW, "call_a1", "1",
                new ConfirmationAnswer.Yes(), false);
        JournalEntry auto = new JournalEntry.ConfirmAnswered(TASK, NOW, "call_a1", "1",
                new ConfirmationAnswer.Yes(), true);

        assertThat(state(received(), response(1, call("call_a1", "x")), manual).counters().modelCalls()).isZero();
        assertThat(state(received(), response(1, call("call_a1", "x")), auto).counters().modelCalls()).isEqualTo(1);
    }

    @Test
    void callEndWithoutCallBeginIsJrn003() {
        assertCode("CORE-JRN-003", () -> state(received(), response(1, call("call_a1", "x")), end(1, CallStatus.OK)));
    }

    @Test
    void secondCallBeginWhileOpenIsJrn003() {
        assertCode("CORE-JRN-003", () -> state(received(), begin(1, "call_a1"), begin(2, "call_a2")));
    }

    @Test
    void entryAfterRunDoneOtherThanTurnIsJrn003() {
        JournalEntry done = new JournalEntry.RunDone(TASK, NOW, ExitReason.DONE, "итог", List.of(), List.of());
        JournalEntry turnClosed = new JournalEntry.TurnClosed(TASK, NOW, JournalEntry.TurnKind.MAIN,
                JournalEntry.TurnOutcome.CLOSED, null);

        assertThat(state(received(), done, turnClosed).runDone()).isPresent();
        assertCode("CORE-JRN-003", () -> state(received(), done, response(1, reply("ещё", 1))));
    }

    @Test
    void brokenOrderMessageNamesPosition() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> state(received(), end(1, CallStatus.OK)))
                .hasMessage("journal order broken at 2: call_end 1 without call_begin");
    }
}
