package org.example.core.boundary.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.example.core.boundary.fake.FakeModel.call;
import static org.example.core.boundary.usecase.SendFixture.NOW;
import static org.example.core.boundary.usecase.SendFixture.OLD;

import java.util.List;
import java.util.Map;

import org.example.core.boundary.fake.FakeToolPort.Invocation;
import org.example.core.boundary.fake.ScriptedUser;
import org.example.core.boundary.port.ToolOutcome;
import org.example.core.domain.answer.HumanAnswer;
import org.example.core.domain.exit.ExitReason;
import org.example.core.domain.journal.JournalEntry;
import org.example.core.domain.journal.JournalEntry.CallStatus;
import org.example.core.domain.journal.JournalEntry.DecidedBy;
import org.example.core.domain.journal.JournalEntry.ResumeAfter;
import org.example.core.domain.journal.JournalEntry.Via;
import org.example.core.domain.window.Window;
import org.junit.jupiter.api.Test;

class HumanAnswerFlowTest {

    private final SendFixture core = new SendFixture();

    private List<String> toolMessages() {
        return core.model.requests.getLast().window().messages().stream()
                .filter(Window.Message.Tool.class::isInstance).map(Window.Message.Tool.class::cast)
                .map(Window.Message.Tool::text).toList();
    }

    @Test
    void sendQuestionIsAskedInTerminal() {
        core.crashedInsideSend();
        core.model.thenText("итог");
        ScriptedUser user = new ScriptedUser("1");

        StartUseCase.Result result = core.start(user).resume();

        assertThat(user.asked).singleElement().satisfies(question -> assertThat(question).contains("t-41",
                "тренч и джинсы", "1 — дошло, 2 — отправить ещё раз, 3 — не отправлять"));
        assertThat(core.only(JournalEntry.HumanAnswered.class))
                .isEqualTo(new JournalEntry.HumanAnswered(OLD, NOW, 1, HumanAnswer.SENT, Via.CHAT));
        assertThat(core.tools.invocations).isEmpty();
        assertThat(result.exitCode()).isZero();
    }

    @Test
    void invalidChatAnswerIsAskedAgain() {
        core.crashedInsideSend();
        core.model.thenText("итог");
        ScriptedUser user = new ScriptedUser("да", "4", "sent", "3");

        core.start(user).resume();

        assertThat(user.asked).hasSize(4);
        assertThat(core.only(JournalEntry.HumanAnswered.class).answer()).isEqualTo(HumanAnswer.SKIP);
    }

    @Test
    void enterOnSendQuestionExitsWithNeedsHuman() {
        core.crashedInsideSend();
        ScriptedUser user = new ScriptedUser("");

        StartUseCase.Result result = core.start(user).resume();

        assertThat(result.tasks()).containsExactly(new StartUseCase.TaskRun(OLD,
                new StepLoop.Outcome.Finished(ExitReason.NEEDS_HUMAN)));
        assertThat(result.exitCode()).isEqualTo(4);
        assertThat(user.shown).singleElement().satisfies(text -> assertThat(text).contains("тренч и джинсы",
                "core answer t-41 sent|retry|skip"));
        assertThat(core.journal.of(JournalEntry.HumanAnswered.class)).isEmpty();
        assertThat(core.journal.of(JournalEntry.RunDone.class)).isEmpty();
    }

    @Test
    void withoutTerminalNothingIsAsked() {
        core.crashedInsideSend();
        ScriptedUser user = new ScriptedUser(false);

        StartUseCase.Result result = core.start(user).resume();

        assertThat(user.asked).isEmpty();
        assertThat(user.shown).singleElement().satisfies(text -> assertThat(text).contains("core answer t-41"));
        assertThat(result.exitCode()).isEqualTo(4);
    }

    @Test
    void waitingTaskWithoutTerminalDoesNotBlockNewTask() {
        core.crashedInsideSend();
        core.model.thenText("итог новой");

        StartUseCase.Result result = core.start(new ScriptedUser(false)).run("t-42", "собери образ");

        assertThat(result.tasks()).hasSize(2);
        assertThat(result.exitCode()).isZero();
        assertThat(core.journal.of(JournalEntry.ReminderShown.class)).isEmpty();
    }

    @Test
    void humanSentLeadsToRunDone() {
        core.waiting();
        core.answers().answer("t-41", "sent");
        core.model.thenText("Отправлено");

        StartUseCase.Result result = core.start(new ScriptedUser(false)).resume();

        assertThat(core.only(JournalEntry.CallEnd.class)).isEqualTo(new JournalEntry.CallEnd(OLD, NOW, 1,
                CallStatus.OK, "interrupted; человек: дошло", null, DecidedBy.HUMAN, false));
        assertThat(core.tools.invocations).isEmpty();
        assertThat(toolMessages()).containsExactly("interrupted; человек: дошло");
        assertThat(core.only(JournalEntry.RunDone.class).reason()).isEqualTo(ExitReason.DONE);
        assertThat(result.exitCode()).isZero();
    }

    @Test
    void humanRetrySendsWithSameMessageId() {
        core.waiting();
        core.answers().answer("t-41", "retry");
        core.model.thenText("Отправлено");

        core.start(new ScriptedUser(false)).resume();

        assertThat(core.tools.invocations).containsExactly(SendFixture.resend());
        assertThat(core.journal.of(JournalEntry.CallBegin.class)).hasSize(1);
        JournalEntry.CallEnd end = core.only(JournalEntry.CallEnd.class);
        assertThat(end.status()).isEqualTo(CallStatus.OK);
        assertThat(end.decidedBy()).isEqualTo(DecidedBy.HUMAN);
        assertThat(end.retried()).isTrue();
        assertThat(core.only(JournalEntry.RunDone.class).reason()).isEqualTo(ExitReason.DONE);
    }

    /** Подъём после ответа {@code retry}: ядро падает после повторной отправки, до {@code call_end}. */
    private static void crashInsideHumanRetry(SendFixture core) {
        core.waiting();
        core.answers().answer("t-41", "retry");
        core.tools.afterEffect = () -> {
            core.tools.afterEffect = () -> {
            };
            throw new IllegalStateException("kill -9");
        };
        assertThatThrownBy(() -> core.start(new ScriptedUser(false)).resume()).hasMessage("kill -9");
        assertThat(core.tools.invocations).containsExactly(SendFixture.resend());
        assertThat(core.journal.of(JournalEntry.CallEnd.class)).isEmpty();
    }

    @Test
    void crashAfterHumanRetryIsCheckedNotResent() {
        SendFixture core = new SendFixture("outfit_send_check");
        crashInsideHumanRetry(core);
        core.tools.then(new ToolOutcome.Ok("{\"message_id\":\"t-41:1\",\"status\":\"sent\",\"attempts\":1}"));
        core.model.thenText("Отправлено");

        core.start(new ScriptedUser(false)).resume();

        assertThat(core.tools.invocations).extracting(Invocation::tool)
                .containsExactly("outfit_send", "outfit_send_check");
        assertThat(core.only(JournalEntry.CallEnd.class).decidedBy()).isEqualTo(DecidedBy.CHECK);
        assertThat(core.only(JournalEntry.RunDone.class).reason()).isEqualTo(ExitReason.DONE);
    }

    @Test
    void crashAfterHumanRetryWithoutClearOutcomeAsksAgain() {
        crashInsideHumanRetry(core);
        core.model.thenText("Отправлено");
        ScriptedUser user = new ScriptedUser("1");

        core.start(user).resume();

        assertThat(user.asked).hasSize(1);
        assertThat(core.tools.invocations).containsExactly(SendFixture.resend());
        assertThat(core.journal.of(JournalEntry.WaitingHuman.class)).hasSize(2);
        assertThat(core.only(JournalEntry.CallEnd.class).result()).isEqualTo("interrupted; человек: дошло");
    }

    @Test
    void humanSkipDoesNotSend() {
        core.waiting();
        core.answers().answer("t-41", "skip");
        core.model.thenText("Не отправляю");

        core.start(new ScriptedUser(false)).resume();

        assertThat(core.tools.invocations).isEmpty();
        assertThat(core.only(JournalEntry.CallEnd.class)).isEqualTo(new JournalEntry.CallEnd(OLD, NOW, 1,
                CallStatus.INTERRUPTED, "не отправлено по решению человека", null, DecidedBy.HUMAN, false));
        assertThat(toolMessages()).containsExactly("не отправлено по решению человека");
        assertThat(core.only(JournalEntry.RunDone.class).reason()).isEqualTo(ExitReason.DONE);
    }

    @Test
    void retryWithUnknownOutcomeAsksHumanAgain() {
        core.crashedInsideSend();
        core.tools.then(new ToolOutcome.Unknown("timeout"));
        core.model.thenText("итог");
        ScriptedUser user = new ScriptedUser("2", "1");

        core.start(user).resume();

        assertThat(user.asked).hasSize(2);
        assertThat(core.tools.invocations).containsExactly(SendFixture.resend());
        assertThat(core.journal.of(JournalEntry.WaitingHuman.class)).hasSize(2);
        assertThat(core.only(JournalEntry.CallEnd.class).result()).isEqualTo("interrupted; человек: дошло");
    }

    @Test
    void resumeAfterHumanAnswerIsCounted() {
        core.waiting();
        core.answers().answer("t-41", "sent");
        core.model.thenText("итог");

        core.start(new ScriptedUser(false)).resume();

        assertThat(core.only(JournalEntry.RunResumed.class))
                .isEqualTo(new JournalEntry.RunResumed(OLD, NOW, 1, ResumeAfter.HUMAN_ANSWER));
    }

    @Test
    void chatAnswerIsNotLift() {
        core.tools.then(new ToolOutcome.Unknown("timeout"));
        core.model.thenCalls(call("c1", "outfit_send", Map.of("text", "образ"))).thenText("итог");

        StartUseCase.Result result = core.start(new ScriptedUser("1")).run("t-42", "отправь образ");

        assertThat(core.only(JournalEntry.HumanAnswered.class).via()).isEqualTo(Via.CHAT);
        assertThat(core.journal.of(JournalEntry.RunResumed.class)).isEmpty();
        assertThat(result.exitCode()).isZero();
    }
}
