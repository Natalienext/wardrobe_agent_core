package org.example.core.domain.exit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.example.core.domain.Fixtures.call;
import static org.example.core.domain.Fixtures.received;
import static org.example.core.domain.Fixtures.reply;
import static org.example.core.domain.Fixtures.response;
import static org.example.core.domain.Fixtures.skipped;
import static org.example.core.domain.Fixtures.state;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.example.core.domain.Fixtures;
import org.example.core.domain.TaskId;
import org.example.core.domain.TaskState;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.SkipReason;
import org.junit.jupiter.api.Test;

class ExitActionsTest {

    @Test
    void everyReasonHasAction() {
        for (ExitReason reason : ExitReason.values()) {
            assertThat(ExitActions.of(reason)).as(reason.name()).isNotNull();
            assertThat(ExitActions.of(reason).message()).as(reason.name()).isNotBlank();
        }
    }

    @Test
    void codesFollowDesign() {
        assertThat(ExitActions.of(ExitReason.DONE).exitCode()).hasValue(0);
        assertThat(ExitActions.of(ExitReason.MAX_TURNS).exitCode()).hasValue(2);
        assertThat(ExitActions.of(ExitReason.BUDGET).exitCode()).hasValue(2);
        assertThat(ExitActions.of(ExitReason.ERRORS_IN_ROW).exitCode()).hasValue(2);
        assertThat(ExitActions.of(ExitReason.NEEDS_HUMAN).exitCode()).hasValue(4);
        assertThat(ExitActions.of(ExitReason.PARKED).exitCode()).hasValue(3);
        assertThat(ExitActions.of(ExitReason.AUTO_CLOSED).exitCode()).isEmpty();
        assertThat(ExitActions.of(ExitReason.NEEDS_HUMAN).runDone()).isFalse();
        assertThat(ExitActions.of(ExitReason.AUTO_CLOSED).runDone()).isTrue();
    }

    @Test
    void exitPolicyProducesEveryReason() {
        ExitPolicy policy = new ExitPolicy(new Limits(2, 100, 1, 1));
        JournalEntry.WaitingHuman waiting = new JournalEntry.WaitingHuman(Fixtures.TASK, Fixtures.NOW, 1,
                "outfit_send", "t-42:1", "none", "образ");
        JournalEntry.ReminderShown reminder = new JournalEntry.ReminderShown(Fixtures.TASK, Fixtures.NOW,
                new TaskId("t-43"));
        JournalEntry.RunResumed resumed = new JournalEntry.RunResumed(Fixtures.TASK, Fixtures.NOW, 1,
                JournalEntry.ResumeAfter.CRASH);
        Set<ExitReason> produced = EnumSet.noneOf(ExitReason.class);

        policy.onStep(state(received(), response(1, reply("итог", 10)))).ifPresent(produced::add);
        policy.onStep(state(received(), response(1, reply("", 10)))).ifPresent(produced::add);
        policy.onStep(state(received(), response(1, reply("", 100, call("c1", "x"))),
                skipped("c1", SkipReason.REFUSED))).ifPresent(produced::add);
        policy.onStep(state(received(), response(1, call("c1", "x")), skipped("c1", SkipReason.REFUSED),
                response(2, call("c2", "x")), skipped("c2", SkipReason.REFUSED))).ifPresent(produced::add);
        produced.add(policy.onHumanDeferred());
        for (TaskState state : List.of(state(received(), resumed), state(received(), waiting, reminder))) {
            if (policy.onStart(state, ExitPolicy.Mode.RUN) instanceof ExitPolicy.StartDecision.Finish finish) {
                produced.add(finish.reason());
            }
        }

        assertThat(produced).containsExactlyInAnyOrder(ExitReason.values());
    }
}
