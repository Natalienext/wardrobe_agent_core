package org.example.core.boundary.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.example.core.boundary.usecase.SendFixture.NOW;
import static org.example.core.boundary.usecase.SendFixture.OLD;

import org.example.core.domain.CoreException;
import org.example.core.domain.answer.HumanAnswer;
import org.example.core.domain.exit.ExitReason;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.Via;
import org.junit.jupiter.api.Test;

class AnswerUseCaseTest {

    private final SendFixture core = new SendFixture();

    private void assertRejected(String code, String message, String taskId, String answer) {
        int written = core.journal.entries.size();
        assertThatThrownBy(() -> core.answers().answer(taskId, answer))
                .isInstanceOfSatisfying(CoreException.class, e -> {
                    assertThat(e.code()).isEqualTo(code);
                    assertThat(e.getMessage()).isEqualTo(message);
                });
        assertThat(core.journal.entries).hasSize(written);
    }

    @Test
    void answerWritesOnlyHumanAnswer() {
        core.waiting();
        int written = core.journal.entries.size();

        core.answers().answer("t-41", "retry");

        assertThat(core.journal.entries).hasSize(written + 1);
        assertThat(core.journal.entries.getLast())
                .isEqualTo(new JournalEntry.HumanAnswered(OLD, NOW, 1, HumanAnswer.RETRY, Via.CLI));
        assertThat(core.tools.invocations).isEmpty();
    }

    @Test
    void unknownTaskIsCli002() {
        assertRejected("CORE-CLI-002", "task t-99 not found", "t-99", "sent");
    }

    @Test
    void taskThatDoesNotWaitIsCli003() {
        String message = "task t-41 is not waiting for human";
        core.crashedInsideSend();
        assertRejected("CORE-CLI-003", message, "t-41", "sent");

        core.journal.entries.clear();
        core.waiting();
        core.answers().answer("t-41", "sent");
        assertRejected("CORE-CLI-003", message, "t-41", "retry");

        core.journal.entries.clear();
        core.waiting();
        core.journal.append(new JournalEntry.RunDone(OLD, NOW, ExitReason.AUTO_CLOSED, "", null, null));
        assertRejected("CORE-CLI-003", message, "t-41", "sent");
    }

    @Test
    void wrongAnswerIsCli004() {
        core.waiting();

        assertRejected("CORE-CLI-004", "answer must be sent, retry or skip", "t-41", "да");
    }
}
