package org.example.core.domain.exit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.example.core.domain.Fixtures.assertCode;
import static org.example.core.domain.Fixtures.begin;
import static org.example.core.domain.Fixtures.call;
import static org.example.core.domain.Fixtures.end;
import static org.example.core.domain.Fixtures.received;
import static org.example.core.domain.Fixtures.reply;
import static org.example.core.domain.Fixtures.response;
import static org.example.core.domain.Fixtures.skipped;
import static org.example.core.domain.Fixtures.state;

import java.util.List;

import org.example.core.domain.Fixtures;
import org.example.core.domain.ModelReply;
import org.example.core.domain.TaskId;
import org.example.core.domain.Usage;
import org.example.core.domain.answer.HumanAnswer;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.CallStatus;
import org.example.core.domain.journal.JournalEntry.SkipReason;
import org.junit.jupiter.api.Test;

class ExitPolicyTest {

    private final ExitPolicy policy = new ExitPolicy(new Limits(3, 1_000, 3, 5));

    @Test
    void textWithoutCallsFinishesWithDone() {
        assertThat(policy.onStep(state(received(), response(1, reply("Вот образ", 10))))).contains(ExitReason.DONE);
    }

    @Test
    void newTaskHasNoReason() {
        assertThat(policy.onStep(state(received()))).isEmpty();
    }

    @Test
    void modelCallLimitStopsWithMaxTurns() {
        assertThat(policy.onStep(state(received(),
                response(1, call("c1", "x")), skipped("c1", SkipReason.REFUSED),
                response(2, call("c2", "x")), skipped("c2", SkipReason.REFUSED))))
                .isEmpty();
        assertThat(policy.onStep(state(received(),
                response(1, call("c1", "x")), skipped("c1", SkipReason.REFUSED),
                response(2, call("c2", "x")), skipped("c2", SkipReason.REFUSED),
                response(3, call("c3", "x")), skipped("c3", SkipReason.REFUSED))))
                .contains(ExitReason.MAX_TURNS);
    }

    @Test
    void tokenLimitStopsWithBudget() {
        assertThat(policy.onStep(state(received(), response(1, reply("", 999, call("c1", "x"))),
                skipped("c1", SkipReason.REFUSED)))).isEmpty();
        assertThat(policy.onStep(state(received(), response(1, reply("", 1_000, call("c1", "x"))),
                skipped("c1", SkipReason.REFUSED)))).contains(ExitReason.BUDGET);
    }

    @Test
    void differentErrorsInRowStop() {
        assertThat(policy.onStep(state(received(),
                response(1, call("c1", "nope")), skipped("c1", SkipReason.UNKNOWN_TOOL),
                response(2, call("c2", "x")), skipped("c2", SkipReason.INVALID_ARGS),
                response(3, call("c3", "wardrobe_search")), begin(1, "c3"), end(1, CallStatus.ERROR))))
                .contains(ExitReason.ERRORS_IN_ROW);
    }

    @Test
    void successResetsErrors() {
        ExitPolicy roomy = new ExitPolicy(new Limits(10, 1_000, 2, 5));

        assertThat(roomy.onStep(state(received(),
                response(1, call("c1", "nope")), skipped("c1", SkipReason.UNKNOWN_TOOL),
                response(2, call("c2", "wardrobe_search")), begin(1, "c2"), end(1, CallStatus.OK),
                response(3, call("c3", "x")), skipped("c3", SkipReason.INVALID_ARGS))))
                .isEmpty();
    }

    @Test
    void refusalIsNotError() {
        ExitPolicy roomy = new ExitPolicy(new Limits(10, 1_000, 2, 5));

        assertThat(roomy.onStep(state(received(),
                response(1, call("c1", "x")), skipped("c1", SkipReason.REFUSED),
                response(2, call("c2", "x")), skipped("c2", SkipReason.EDITED),
                response(3, call("c3", "x")), skipped("c3", SkipReason.REFUSED))))
                .isEmpty();
    }

    @Test
    void emptyReplyCountsAsError() {
        ExitPolicy roomy = new ExitPolicy(new Limits(10, 1_000, 2, 5));

        assertThat(roomy.onStep(state(received(), response(1, reply("", 10))))).isEmpty();
        assertThat(roomy.onStep(state(received(), response(1, reply("", 10)), response(2, reply("  ", 10)))))
                .contains(ExitReason.ERRORS_IN_ROW);
    }

    @Test
    void truncatedReplyIsNotDone() {
        ModelReply cut = new ModelReply("Вот обр", List.of(), new Usage(10, 5, 15), "length", "m");

        assertThat(policy.onStep(state(received(), response(1, cut)))).isEmpty();
        assertThat(state(received(), response(1, cut)).counters().errorsInRow()).isEqualTo(1);
    }

    @Test
    void nonPositiveLimitIsCfg002() {
        assertCode("CORE-CFG-002", () -> new Limits(0, 1, 1, 1));
        assertCode("CORE-CFG-002", () -> new Limits(1, 0, 1, 1));
        assertCode("CORE-CFG-002", () -> new Limits(1, 1, -1, 1));
        assertCode("CORE-CFG-002", () -> new Limits(1, 1, 1, 0));
    }

    private static JournalEntry.RunResumed resumed(int no) {
        return new JournalEntry.RunResumed(Fixtures.TASK, Fixtures.NOW, no, JournalEntry.ResumeAfter.CRASH);
    }

    @Test
    void sixthLiftParksTask() {
        JournalEntry[] fiveLifts = {received(), resumed(1), resumed(2), resumed(3), resumed(4), resumed(5)};
        JournalEntry[] fourLifts = {received(), resumed(1), resumed(2), resumed(3), resumed(4)};

        assertThat(policy.onStart(state(fiveLifts), ExitPolicy.Mode.RESUME))
                .isEqualTo(new ExitPolicy.StartDecision.Finish(ExitReason.PARKED));
        assertThat(policy.onStart(state(fourLifts), ExitPolicy.Mode.RUN))
                .isEqualTo(new ExitPolicy.StartDecision.Resume(true, JournalEntry.ResumeAfter.CRASH));
    }

    @Test
    void unansweredQuestionResumesWithoutLiftEvenAfterLimit() {
        JournalEntry[] entries = {received(), resumed(1), resumed(2), resumed(3), resumed(4), resumed(5),
                response(1, call("q", "ask_user")), Fixtures.asked("q")};

        assertThat(policy.onStart(state(entries), ExitPolicy.Mode.RESUME))
                .isEqualTo(new ExitPolicy.StartDecision.Resume(false, JournalEntry.ResumeAfter.CRASH));
    }

    @Test
    void waitingHumanIsSkippedUntilAnswered() {
        JournalEntry.WaitingHuman waiting = new JournalEntry.WaitingHuman(Fixtures.TASK, Fixtures.NOW, 1,
                "outfit_send", "t-42:1", "none", "образ");
        JournalEntry.HumanAnswered cli = new JournalEntry.HumanAnswered(Fixtures.TASK, Fixtures.NOW, 1,
                HumanAnswer.SENT, JournalEntry.Via.CLI);

        assertThat(policy.onStart(state(received(), waiting), ExitPolicy.Mode.RESUME))
                .isEqualTo(new ExitPolicy.StartDecision.Skip());
        assertThat(policy.onStart(state(received(), waiting, cli), ExitPolicy.Mode.RESUME))
                .isEqualTo(new ExitPolicy.StartDecision.Resume(true, JournalEntry.ResumeAfter.HUMAN_ANSWER));
    }

    @Test
    void remindedTaskIsAutoClosedOnlyByNewTask() {
        JournalEntry.WaitingHuman waiting = new JournalEntry.WaitingHuman(Fixtures.TASK, Fixtures.NOW, 1,
                "outfit_send", "t-42:1", "none", "образ");
        JournalEntry.ReminderShown reminder = new JournalEntry.ReminderShown(Fixtures.TASK, Fixtures.NOW,
                new TaskId("t-43"));

        assertThat(policy.onStart(state(received(), waiting), ExitPolicy.Mode.RUN))
                .isEqualTo(new ExitPolicy.StartDecision.Skip());
        assertThat(policy.onStart(state(received(), waiting, reminder), ExitPolicy.Mode.RESUME))
                .isEqualTo(new ExitPolicy.StartDecision.Skip());
        assertThat(policy.onStart(state(received(), waiting, reminder), ExitPolicy.Mode.RUN))
                .isEqualTo(new ExitPolicy.StartDecision.Finish(ExitReason.AUTO_CLOSED));
        assertThat(policy.onStart(state(received(), waiting, reminder, waiting), ExitPolicy.Mode.RUN))
                .isEqualTo(new ExitPolicy.StartDecision.Skip());
    }
}
