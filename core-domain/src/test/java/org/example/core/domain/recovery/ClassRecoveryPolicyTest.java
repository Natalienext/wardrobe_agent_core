package org.example.core.domain.recovery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.Optional;

import org.example.core.domain.Fixtures;
import org.example.core.domain.answer.HumanAnswer;
import org.example.core.domain.journal.JournalEntry.CallBegin;
import org.example.core.domain.recovery.RecoveryDecision.ApplyHuman;
import org.example.core.domain.recovery.RecoveryDecision.AskHuman;
import org.example.core.domain.recovery.RecoveryDecision.Check;
import org.example.core.domain.recovery.RecoveryDecision.GiveUp;
import org.example.core.domain.recovery.RecoveryDecision.Retry;
import org.example.core.domain.tool.ToolClass;
import org.example.core.domain.tool.ToolSpec;
import org.junit.jupiter.api.Test;

class ClassRecoveryPolicyTest {

    private static final ToolSpec READ = new ToolSpec("wardrobe_search", ToolClass.READ, Optional.empty(), false,
            null, true);
    private static final ToolSpec WRITE = new ToolSpec("wardrobe_add_item", ToolClass.WRITE_KEYED, Optional.empty(),
            true, "idempotency_key", true);

    private final ClassRecoveryPolicy policy = new ClassRecoveryPolicy();

    private static ToolSpec send(String check) {
        return new ToolSpec("outfit_send", ToolClass.IRREVERSIBLE, Optional.of(check), true, "message_id", true);
    }

    private static CallBegin begin(ToolSpec spec, String key) {
        return new CallBegin(Fixtures.TASK, Fixtures.NOW, 3, "c1", spec.name(), spec.cls(), Map.of(), key);
    }

    @Test
    void readIsRetriedWithoutKey() {
        assertThat(policy.decide(READ, begin(READ, null), Optional.empty())).isEqualTo(new Retry(null));
    }

    @Test
    void writeKeyedIsRetriedWithJournaledKey() {
        assertThat(policy.decide(WRITE, begin(WRITE, "ключ-из-журнала"), Optional.empty()))
                .isEqualTo(new Retry("ключ-из-журнала"));
    }

    @Test
    void irreversibleIsCheckedOrLeftToHuman() {
        ToolSpec checked = send("outfit_send_check");
        ToolSpec unchecked = send("none");

        assertThat(policy.decide(checked, begin(checked, "t-42:3"), Optional.empty()))
                .isEqualTo(new Check("outfit_send_check", "t-42:3"));
        assertThat(policy.decide(unchecked, begin(unchecked, "t-42:3"), Optional.empty())).isEqualTo(new AskHuman());
    }

    @Test
    void humanAnswerIsAppliedInsteadOfCheck() {
        ToolSpec checked = send("outfit_send_check");
        for (HumanAnswer answer : HumanAnswer.values()) {
            assertThat(policy.decide(checked, begin(checked, "t-42:3"), Optional.of(answer)))
                    .isEqualTo(new ApplyHuman(answer));
        }
    }

    @Test
    void liveUnknownIsRetriedOnceOrChecked() {
        ToolSpec checked = send("outfit_send_check");
        ToolSpec unchecked = send("none");

        assertThat(policy.onLiveUnknown(READ, begin(READ, null), 0)).isEqualTo(new Retry(null));
        assertThat(policy.onLiveUnknown(READ, begin(READ, null), 1)).isEqualTo(new GiveUp());
        assertThat(policy.onLiveUnknown(WRITE, begin(WRITE, "t-42:3"), 0)).isEqualTo(new Retry("t-42:3"));
        assertThat(policy.onLiveUnknown(WRITE, begin(WRITE, "t-42:3"), 1)).isEqualTo(new GiveUp());
        assertThat(policy.onLiveUnknown(checked, begin(checked, "t-42:3"), 0))
                .isEqualTo(new Check("outfit_send_check", "t-42:3"));
        assertThat(policy.onLiveUnknown(unchecked, begin(unchecked, "t-42:3"), 0)).isEqualTo(new AskHuman());
    }

    @Test
    void dialogHasNothingToRecover() {
        ToolSpec dialog = new ToolSpec("ask_user", ToolClass.DIALOG, Optional.empty(), false, null, true);

        assertThatThrownBy(() -> policy.decide(dialog, begin(dialog, null), Optional.empty()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void onlyKnownSingleStatusIsTrusted() {
        assertThat(CheckStatus.parse("{\"message_id\":\"t:1\",\"status\":\"sent\",\"attempts\":1}"))
                .isEqualTo(CheckStatus.SENT);
        assertThat(CheckStatus.parse("{\"status\" : \"not_sent\"}")).isEqualTo(CheckStatus.NOT_SENT);
        assertThat(CheckStatus.parse("{\"status\":\"unknown\"}")).isEqualTo(CheckStatus.UNKNOWN);
        assertThat(CheckStatus.parse("{\"status\":\"SENT\"}")).isEqualTo(CheckStatus.UNKNOWN);
        assertThat(CheckStatus.parse("{\"status\":\"sent\",\"old\":{\"status\":\"not_sent\"}}"))
                .isEqualTo(CheckStatus.UNKNOWN);
        assertThat(CheckStatus.parse("sent")).isEqualTo(CheckStatus.UNKNOWN);
        assertThat(CheckStatus.parse(null)).isEqualTo(CheckStatus.UNKNOWN);
    }
}
